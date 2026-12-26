package com.wf.mineassault.fx.client;

import com.wf.gemrender.particle.*;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.fx.CasingSound;
import com.wf.mineassault.fx.debug.FxProbe;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.view.GunDrawObservers;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.client.MuzzleEffects;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.fx.api.WFLights;
import com.wf.wflib.magazine.api.MagContents;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Locale;

/**
 * Muzzle flash, smoke, sparks and spent cases ({@link CaseFlight}, then GemRender particles), spawned where the gun
 * is drawn: first person from the hand pass ({@code ViewmodelRenderer}), others from the item render
 * ({@code PackItemAppearance}). Shots queue in {@link #PENDING} per shooter: one flash per draw, every due case at a
 * draw. Each flash / case undrawn for {@link #PENDING_TICKS} after its own shot => dropped, case sound from the
 * shooter's feet (pack {@code casing.delay}). Client thread.
 */
public final class MuzzleFx {
    /** Flash size (blocks) and life (s); billboards past the core; smoke puffs; sparks. */
    record Preset(float size, float life, int petals, int smoke, int sparks, float tint) {
    }

    static final Preset PISTOL = new Preset(0.16F, 0.05F, 1, 1, 0, 1);
    static final Preset RIFLE = new Preset(0.24F, 0.05F, 2, 2, 1, 1);
    static final Preset MG = new Preset(0.34F, 0.05F, 2, 3, 2, 1);
    static final Preset SNIPER = new Preset(0.40F, 0.06F, 3, 3, 1, 1);
    static final Preset SHOTGUN = new Preset(0.40F, 0.06F, 2, 4, 3, 1);
    static final Preset LAUNCHER = new Preset(0.60F, 0.08F, 3, 8, 0, 1);
    static final Preset SUPPRESSED = new Preset(0.07F, 0.04F, 0, 1, 0, 0.35F);
    /** Muzzle light peak = this * size^2 * tint (rifle ~40: E ~1 at 6 blocks); life, ticks. */
    static final float LIGHT = 700, LIGHT_LIFE = 1.5F;
    static final int PENDING_TICKS = 3;
    /** Fouling per shot = preset puff count; decays per tick. Puff chance 0 at {@code FOUL_MIN}, 1 at {@code FOUL_FULL}. */
    static final float FOUL_MIN = 4, FOUL_FULL = 14, FOUL_DECAY = 0.15F;
    /** Queued cases per shooter; beyond => oldest played by fallback. */
    static final int MAX_CASES = 32;
    /** Queued flashes per shooter (> 1 shot per frame). */
    static final int MAX_FLASHES = 2;
    /** Ejection speed (blocks/s) along `eject` +X / world up (scaled 1 + min(0, out.y)) / back. */
    static final float EJECT_OUT = 2.2F;
    static final float EJECT_UP = 1.8F;
    static final float EJECT_BACK = 0.4F;
    /** Launch speed factor of a {@link #kept} case: flicked by a hand-worked action, not the gas / recoil cycle. */
    static final float EJECT_HAND = 0.6F;
    /** Launch speed factor of a belt link: falls beside its case, not on it. */
    static final float EJECT_LINK = 0.7F;
    /** s past {@code ejectDelay} a ride case waits for the bolt to carry it out ({@link #rode}). */
    static final float RIDE_GRACE = 0.35F;
    /** Cylinder dump: s between cases, spawn scatter (blocks, sigma) about EJECT, launch speed sigma (blocks/s). */
    static final float DUMP_STAGGER = 0.03F;
    static final double DUMP_SPREAD = 0.008, DUMP_DRIFT = 0.25;
    /** Single-chamber break-open: speed (blocks/s) along `eject` +X, the opened bore's rear. */
    static final float EXTRACT = 1.4F;
    /** Spent launch tube: m/s sideways, rad/s. */
    private static final float TUBE_ASIDE = 0.9F, TUBE_ROLL = 1.5F;
    /** Case start behind `eject` along -X (m): bore side of the port, hidden by the receiver. */
    static final double CHAMBER_INSET = 0.02;
    /** Case spin (rad/s): mouth-out about bore x out; tumble about out (uniform +-); dumped, per axis sigma. */
    static final float SPIN_YAW = 30, SPIN_TUMBLE = 10, SPIN_DUMP = 3;

    /**
     * {@code at}: client seconds, not before (manual cycle cue); {@code tick}: fallback clock start. {@code dump}:
     * dropped out of an open cylinder, not flung from a port. {@code breech}: released from it (undone by
     * {@link #cancel}); {@code ride}: waiting for the bolt; {@code from}: where the bolt let go, null => the port.
     */
    private record Case(CaseKind kind, float at, long tick, boolean dump, @Nullable Breeches.Key breech,
                        boolean ride, @Nullable Vec3 from) {
    }

    private static final class Pending {
        GunDef def;
        @Nullable
        Preset flash;
        int flashes;
        long flashTick;
        final ArrayDeque<Case> cases = new ArrayDeque<>(2);
        /** Fired variants owed their {@link MuzzleEffects} at the next drawn muzzle. */
        final ArrayDeque<ResourceLocation> rounds = new ArrayDeque<>(2);
    }

    private static final Int2ObjectOpenHashMap<Pending> PENDING = new Int2ObjectOpenHashMap<>();
    /** Last drawn muzzle: world (shot origin) and in the shooter's view frame (beams re-anchored per frame). */
    private record Drawn(Vec3 world, Vec3 local, Vec3 dirLocal, ResourceLocation gun, int tick) {
    }

    private static final Map<Entity, Drawn> DRAWN = new WeakHashMap<>();

    /** Most recently drawn local muzzle, only while the same gun is still being drawn. */
    public static @Nullable Vec3 localMuzzle(LocalPlayer player, GunDef def) {
        Drawn d = drawn(player, def);
        return d == null ? null : d.world;
    }

    /**
     * {@code shooter}'s drawn muzzle (first or third person) moved {@code back} metres down the bore, re-anchored to
     * its eye and view at {@code pt}: a beam drawn from it stays on the gun while walking and turning.
     */
    public static @Nullable Vec3 drawnMuzzle(Entity shooter, GunDef def, float pt, double back) {
        Drawn d = drawn(shooter, def);
        if (d == null) {
            return null;
        }
        Vec3 local = d.local.subtract(d.dirLocal.scale(back));
        return shooter.getEyePosition(pt).add(local.xRot(-pitch(shooter, pt)).yRot(-yaw(shooter, pt)));
    }

    private static @Nullable Drawn drawn(Entity shooter, GunDef def) {
        Drawn d = DRAWN.get(shooter);
        return d != null && shooter.tickCount - d.tick >= 0 && shooter.tickCount - d.tick <= 1
                && def.id().equals(d.gun) ? d : null;
    }

    private static float yaw(Entity e, float pt) {
        return e.getViewYRot(pt) * Mth.DEG_TO_RAD;
    }

    private static float pitch(Entity e, float pt) {
        return e.getViewXRot(pt) * Mth.DEG_TO_RAD;
    }
    /** Kept cases per shooter + weapon + gun, ejected at {@link #release}. */
    static final Breeches BREECHES = new Breeches();
    private record Fouling(float level, long tick) {
    }

    private static final Int2ObjectOpenHashMap<Fouling> FOULING = new Int2ObjectOpenHashMap<>();
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Vector3f V = new Vector3f();
    private static long ticks;
    /** Harness: ejection-port puffs ({@code ejectSmoke}). */
    static int ejectSmokes;
    /** Harness: spawn time (flash + smoke + sparks, casings), ns. */
    static long nanos;
    /** Harness: last flash + casing spawn points, casing launch velocity less shooter motion. */
    static Vec3 lastFlash = Vec3.ZERO;
    static Vec3 lastEject = Vec3.ZERO;
    static Vec3 lastEjectV = Vec3.ZERO;
    @Nullable
    static volatile String captured;
    private static int captureFrames;

    private MuzzleFx() {
    }

    /**
     * Preset of a shot in state {@code s}: fitted suppressor whose flash stays hidden ({@link Durability#suppression}),
     * fitted {@code hideFlash}.
     */
    @Nullable
    static Preset preset(GunDef def, GunState s) {
        boolean hider = false;
        for (Holder<Item> a : s.fitted()) {
            if (a.value() instanceof AttachmentItem ai) {
                hider |= ai.def().hideFlash() && !ai.def().suppressor();
            }
        }
        Durability.Suppression sup = Durability.suppression(def, s, Durability.client());
        return preset(def, sup.suppressed() && !sup.flash(), hider);
    }

    /** Suppressor => {@link #SUPPRESSED}; {@code none} => none; flash hider => no flash (smoke, sparks stay). */
    @Nullable
    static Preset preset(GunDef def, boolean suppressor, boolean hider) {
        if (suppressor) {
            return SUPPRESSED;
        }
        Preset p = switch (def.flash()) {
            case NONE -> null;
            case PISTOL -> PISTOL;
            case RIFLE -> RIFLE;
            case SHOTGUN -> SHOTGUN;
            case MG -> MG;
            case SNIPER -> SNIPER;
            case LAUNCHER -> LAUNCHER;
            case SUPPRESSED -> SUPPRESSED;
        };
        return p == null || !hider ? p : new Preset(0, 0, 0, p.smoke, p.sparks, 0);
    }

    /**
     * A shot of variant {@code fired} (null unknown): flash + its case, kept in the breech for manual or open + internal
     * feed (launchers), else ejected.
     */
    public static void shot(Entity shooter, GunDef def, GunState s, @Nullable ResourceLocation fired) {
        FxProbe.PROBE.shotCalls++;
        Pending p = PENDING.computeIfAbsent(shooter.getId(), k -> new Pending());
        p.def = def;
        p.flash = preset(def, s);
        p.flashes = p.flash == null ? 0 : Math.min(p.flashes + 1, MAX_FLASHES);
        p.flashTick = ticks;
        if (fired == null) {
            return;
        }
        if (p.rounds.size() < MAX_FLASHES) {
            p.rounds.add(fired);
        }
        if (kept(def)) {
            BREECHES.shot(key(shooter, def.id()), fired, GunLogic.cylinder(def));
            return;
        }
        float delay = def.effects().ejectDelay();
        float at = GunFx.latest() + delay;
        long tick = ticks + Math.round(delay * 20);
        CaseKind k = CaseKind.of(fired, false);
        if (k != null) {
            queue(shooter, p, new Case(k, at, tick, false, null, false, null));
        }
        ResourceLocation link = shedLink(s.mag().map(m -> m.def().belt()).orElse(null));
        if (link != null) {
            queue(shooter, p, new Case(CaseKind.link(link), at, tick, false, null, false, null));
        }
    }

    /** Loose link a shot off {@code belt} throws; null none. */
    @Nullable
    static ResourceLocation shedLink(@Nullable MagazineDef.Belt belt) {
        return belt != null && belt.disintegrating() ? belt.empty() : null;
    }

    /** Case kept in the breech until a hand opens it ({@link #release}). */
    static boolean kept(GunDef def) {
        return def.action() == GunDef.Action.MANUAL
                || def.action() == GunDef.Action.OPEN && GunLogic.internalFeed(def);
    }

    /** Case drawn out rearward along the opened barrel, `eject` on it at the case's centre. */
    private static boolean breakOpen(GunDef def) {
        return def.feed() instanceof GunDef.Feed.Internal in && in.cylinder() && in.capacity() == 1;
    }

    private static void queue(Entity shooter, Pending p, Case c) {
        if (p.cases.size() >= MAX_CASES) {
            fallback(shooter, p.def, p.cases.poll());
        }
        p.cases.add(c);
    }

    /**
     * Breech opened (cycle, load, unload) in state {@code s} (null unknown) at client second {@code at}: its kept case
     * after {@code ejectDelay}; cylinder: {@link GunState#spent} cases dumped, staggered {@link #DUMP_STAGGER}.
     * {@code ride}: the bolt carries it out ({@link #rode}), else {@link #RIDE_GRACE} later from the port.
     */
    public static void release(Entity shooter, GunDef def, @Nullable GunState s, float at, boolean ride) {
        boolean dump = GunLogic.cylinder(def);
        int spent = s == null ? 0 : dump ? s.spent() : s.bolt() == Bolt.SPENT ? 1 : 0;
        List<ResourceLocation> out = BREECHES.release(key(shooter, def.id()), dump, spent,
                () -> defaultRound(def, s));
        queue(shooter, def, out, false, at, dump, ride);
    }

    /** Live {@code rounds} thrown out unfired (cycle / unjam of a chambered round, revolver unload), as {@link #release}. */
    public static void live(Entity shooter, GunDef def, List<ResourceLocation> rounds, float at, boolean ride) {
        queue(shooter, def, rounds, true, at, GunLogic.cylinder(def), ride);
    }

    private static void queue(Entity shooter, GunDef def, List<ResourceLocation> rounds, boolean live, float at,
                              boolean dump, boolean ride) {
        at += def.effects().ejectDelay() + (ride ? RIDE_GRACE : 0);
        for (int i = 0; i < rounds.size(); i++) {
            CaseKind k = CaseKind.of(rounds.get(i), live);
            if (k == null) {
                continue;
            }
            Pending p = PENDING.computeIfAbsent(shooter.getId(), id -> new Pending());
            p.def = def;
            float t = at + i * DUMP_STAGGER;
            queue(shooter, p, new Case(k, t, ticks + Math.round((t - GunFx.now(0)) * 20), dump, key(shooter, def.id()),
                    ride, null));
        }
    }

    /** {@code shooter}'s action dropped: released cases not yet out stay in the gun. */
    static void cancel(Entity shooter) {
        Pending p = PENDING.get(shooter.getId());
        if (p == null) {
            return;
        }
        float now = GunFx.now(0);
        p.cases.removeIf(c -> {
            if (c.breech == null || c.at <= now) {
                return false;
            }
            if (!c.kind.live()) {
                // its own breech: after a slot change the hand already holds the next gun
                BREECHES.cancel(c.breech);
            }
            return true;
        });
    }

    /** The chambered case / round let go by the bolt at world {@code from} (its centre): the waiting ride case now. */
    public static void rode(int shooter, ResourceLocation weapon, Vec3 from) {
        Pending p = PENDING.get(shooter);
        if (p == null) {
            return;
        }
        for (var it = p.cases.iterator(); it.hasNext(); ) {
            Case c = it.next();
            if (c.ride && weapon.equals(c.breech.weapon())) {
                it.remove();
                p.cases.addFirst(new Case(c.kind, 0, ticks, false, c.breech, false, from));
                return;
            }
        }
    }

    /** {@code shooter}'s spent case has left the breech of its {@code weapon} with serial {@code gun}. */
    public static boolean gone(int shooter, ResourceLocation weapon, long gun) {
        Pending p = PENDING.get(shooter);
        Breeches.Key k = new Breeches.Key(shooter, weapon, gun);
        return BREECHES.released(k)
                && (p == null || p.cases.stream().noneMatch(c -> k.equals(c.breech) && !c.kind.live()));
    }

    /** A spent case of a seen shot is still in {@code weapon}'s breech. */
    static boolean holding(int shooter, ResourceLocation weapon) {
        return BREECHES.holding(key(shooter, weapon));
    }

    /**
     * Variant of the {@code newest}-th latest kept shot of {@code shooter}'s {@code weapon} with serial {@code gun}; null
     * none seen. The drawn gun's serial, not the held one's: a gun being put away keeps its cases.
     */
    @Nullable
    public static ResourceLocation fired(int shooter, ResourceLocation weapon, long gun, int newest) {
        return BREECHES.fired(new Breeches.Key(shooter, weapon, gun), newest);
    }

    /** {@code weapon}'s breech in the gun {@code shooter} holds now. */
    private static Breeches.Key key(Entity shooter, ResourceLocation weapon) {
        long gun = shooter instanceof LivingEntity l && l.getMainHandItem().getItem() instanceof GunItem
                ? Guns.state(l.getMainHandItem()).wear().serial() : 0;
        return new Breeches.Key(shooter.getId(), weapon, gun);
    }

    private static Breeches.Key key(int shooter, ResourceLocation weapon) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity e = level == null ? null : level.getEntity(shooter);
        return e == null ? new Breeches.Key(shooter, weapon, 0) : key(e, weapon);
    }

    /** Variant assumed where none was seen: chambered, next fed, else the first of the feed's calibre; null none. */
    @Nullable
    public static ResourceLocation defaultRound(GunDef def, @Nullable GunState s) {
        if (s != null) {
            if (s.chamber().isPresent()) {
                return s.chamber().get();
            }
            MagContents f = GunLogic.feed(def, s);
            if (f != null && !f.isEmpty()) {
                return f.top();
            }
        }
        ResourceLocation calibre = null;
        if (def.feed() instanceof GunDef.Feed.Internal in) {
            calibre = in.calibres().isEmpty() ? null : in.calibres().getFirst();
        } else if (!def.magazines().isEmpty()) {
            MagazineDef m = MineAssault.content().magazines().get(def.magazines().getFirst());
            calibre = m == null ? null : m.calibre();
        }
        List<AmmoVariant> of = calibre == null ? List.of() : Ammo.variantsOf(calibre);
        return of.isEmpty() ? null : of.getFirst().id();
    }

    /**
     * Shooter drawn this frame holding {@code def} in state {@code s}: sockets world-space ({@code muzzle}/{@code eject}
     * null => none), shot axis, `eject` +X world unit.
     */
    public static void drawn(Entity shooter, GunDef def, GunState s, @Nullable Vec3 muzzle, @Nullable Vec3 eject,
                             Vec3 dir, Vec3 out, float pt) {
        if (muzzle != null) {
            float yaw = yaw(shooter, pt), pitch = pitch(shooter, pt);
            DRAWN.put(shooter, new Drawn(muzzle, muzzle.subtract(shooter.getEyePosition(pt)).yRot(yaw).xRot(pitch),
                    dir.yRot(yaw).xRot(pitch), def.id(), shooter.tickCount));
        }
        ClientLevel level = FxWorld.currentLevel();
        if (level == null) {
            return;
        }
        long t0 = System.nanoTime();
        // Grounded players carry -0.0784 y per tick of gravity they never fall by.
        Vec3 m = shooter.getDeltaMovement();
        Vec3 u = new Vec3(m.x, shooter.onGround() ? 0 : m.y, m.z).scale(20);
        if (FxProbe.PROBE.forceFlash && muzzle != null) {
            Preset f = preset(def, s);
            if (f != null) {
                flash(level, new Preset(f.size, f.life, f.petals, 0, 0, f.tint), muzzle, dir, u, 1);
            }
        }
        if (muzzle != null) {
            BarrelHeatFx.drawn(level, shooter, def, s, muzzle, dir, pt);
            for (GunDrawObservers o : GunDrawObservers.OBSERVERS.values()) {
                o.muzzle(shooter, def, muzzle, dir);
            }
        }
        Pending p = PENDING.get(shooter.getId());
        if (p == null) {
            nanos += System.nanoTime() - t0;
            return;
        }
        if (p.flashes > 0 && muzzle != null) {
            flash(level, p.flash, muzzle, dir, u, p.def.effects().smoke() * foul(shooter.getId(), p.flash.smoke));
            if (p.flash.size > 0) {
                FxProbe.PROBE.lightsMade++;
                WFLights.muzzle(muzzle.x + dir.x * 0.1, muzzle.y + dir.y * 0.1, muzzle.z + dir.z * 0.1,
                        LIGHT * p.flash.size * p.flash.size * p.flash.tint, LIGHT_LIFE);
            }
            p.flashes--;
        }
        while (muzzle != null && !p.rounds.isEmpty()) {
            MuzzleEffects.play(p.rounds.poll(), level, shooter, muzzle, dir);
        }
        if (eject != null) {
            float now = GunFx.now(pt);
            while (!p.cases.isEmpty() && now >= p.cases.peek().at) {
                Case c = p.cases.poll();
                eject(level, p.def, c, eject, muzzle, dir, out, u, pt);
            }
        }
        if (p.flashes == 0 && p.cases.isEmpty() && p.rounds.isEmpty()) {
            PENDING.remove(shooter.getId());
        }
        nanos += System.nanoTime() - t0;
    }

    /** Shot adds {@code puffs} fouling; returns smoke chance, puffs scale with it. */
    private static float foul(int shooter, int puffs) {
        Fouling f = FOULING.get(shooter);
        float level = f == null ? 0 : Math.max(0, f.level - FOUL_DECAY * (ticks - f.tick));
        level += puffs;
        FOULING.put(shooter, new Fouling(level, ticks));
        return Mth.clamp((level - FOUL_MIN) / (FOUL_FULL - FOUL_MIN), 0, 1);
    }

    /** {@code smokeFactor}: gun {@code smoke}, puffs rounded. */
    static void flash(ClientLevel level, Preset f, Vec3 at, Vec3 d, Vec3 u, float smokeFactor) {
        FxProbe.PROBE.flashes++;
        if (FxProbe.PROBE.captureFlash != null && captureFrames == 0) {
            captureFrames = 2;
        }
        lastFlash = at;
        ParticleEmitter fl = FxWorld.emitter(FxKind.FLASH, at.x, at.y, at.z);
        if (fl == null) {
            return;
        }
        if (f.size > 0) {
            fl.spawn(at.x + d.x * 0.02, at.y + d.y * 0.02, at.z + d.z * 0.02, u.x, u.y, u.z, f.life, f.size,
                    RANDOM.nextFloat() * 6.2832F, f.tint);
            for (int i = 1; i <= f.petals; i++) {
                double o = i * 0.35 * f.size;
                double s = 2 + 3 * RANDOM.nextFloat();
                fl.spawn(at.x + d.x * o, at.y + d.y * o, at.z + d.z * o, u.x + d.x * s, u.y + d.y * s, u.z + d.z * s,
                        f.life, f.size * (0.8F - 0.18F * i), RANDOM.nextFloat() * 6.2832F, f.tint);
            }
        }
        ParticleEmitter smoke = FxWorld.emitter(FxKind.SMOKE, at.x, at.y, at.z);
        int look = ParticleLook.lit(level, at.x, at.y, at.z, ParticleLook.WHITE);
        float want = f.smoke * smokeFactor;
        int puffs = (int) want + (RANDOM.nextFloat() < want % 1 ? 1 : 0);
        for (int i = 0; i < puffs; i++) {
            double s = 0.6 + RANDOM.nextFloat();
            smoke.spawn(at.x + d.x * 0.06, at.y + d.y * 0.06, at.z + d.z * 0.06,
                    u.x + d.x * s + RANDOM.nextGaussian() * 0.2, u.y + d.y * s + 0.15 + RANDOM.nextGaussian() * 0.2,
                    u.z + d.z * s + RANDOM.nextGaussian() * 0.2, 0.6F + 0.5F * RANDOM.nextFloat(),
                    0.5F + 0.3F * RANDOM.nextFloat(), RANDOM.nextFloat() * 6.2832F, 1, look);
        }
        if (f.sparks > 0) {
            ParticleEmitter sp = FxWorld.emitter(FxKind.SPARK, at.x, at.y, at.z);
            ParticleCollision.Probe probe = LevelContactProbe.of(level);
            for (int i = 0; i < f.sparks; i++) {
                double s = 12 + 8 * RANDOM.nextFloat();
                sp.spawn(probe, at.x, at.y, at.z, u.x + (d.x + RANDOM.nextGaussian() * 0.12) * s,
                        u.y + (d.y + RANDOM.nextGaussian() * 0.12) * s, u.z + (d.z + RANDOM.nextGaussian() * 0.12) * s,
                        0.25F + 0.2F * RANDOM.nextFloat(), 1, 0, 1, 0);
            }
        }
    }

    /**
     * Case from the chamber ({@code at} less {@link #CHAMBER_INSET} along {@code out}) or where the bolt let go of it,
     * mouth to the muzzle, spun mouth-out about {@code bore x out} ({@link #SPIN_YAW}) + tumble about {@code out};
     * {@link CaseFlight} until its first contact.
     */
    private static void eject(ClientLevel level, GunDef def, Case q, Vec3 at, @Nullable Vec3 muzzle, Vec3 d, Vec3 out,
                              Vec3 u, float pt) {
        CaseKind kind = q.kind;
        boolean dump = q.dump;
        Vector3f o = new Vector3f((float) out.x, (float) out.y, (float) out.z);
        Vector3f b = muzzle == null ? new Vector3f((float) d.x, (float) d.y, (float) d.z)
                : new Vector3f((float) (muzzle.x - at.x), (float) (muzzle.y - at.y), (float) (muzzle.z - at.z));
        boolean tube = kind.tube();
        boolean drawn = dump && !tube && breakOpen(def);
        if (drawn) {
            b.set(o).negate();
        } else {
            b.fma(-b.dot(o), o).normalize();
        }
        Vec3 port = at;
        if (drawn) {
            at = port;
        } else if (dump && !tube) {
            at = at.add(RANDOM.nextGaussian() * DUMP_SPREAD, RANDOM.nextGaussian() * DUMP_SPREAD,
                    RANDOM.nextGaussian() * DUMP_SPREAD);
        } else {
            at = q.from != null ? q.from : at.subtract(out.scale(CHAMBER_INSET));
        }
        // link model still building (first frames of a session / reload): no link
        ParticleEmitter em = kind.link() != null && kind.model() == null ? null
                : FxWorld.emitter(kind, at.x, at.y, at.z);
        if (em == null) {
            return;
        }
        if (kind.link() == null) {
            FxProbe.PROBE.casings++;
            lastEject = at;
        } else {
            FxProbe.PROBE.links++;
        }
        double vx, vy, vz;
        Vector3f w;
        if (tube) {
            // off the shoulder, away from the sight unit
            vx = u.x - d.z * TUBE_ASIDE;
            vy = u.y;
            vz = u.z + d.x * TUBE_ASIDE;
            w = new Vector3f((float) d.x, 0, (float) d.z).mul(TUBE_ROLL);
        } else if (drawn) {
            float r = EXTRACT * (0.85F + 0.3F * RANDOM.nextFloat());
            vx = u.x + out.x * r;
            vy = u.y + out.y * r;
            vz = u.z + out.z * r;
            w = new Vector3f((float) RANDOM.nextGaussian(), (float) RANDOM.nextGaussian(),
                    (float) RANDOM.nextGaussian()).mul(SPIN_DUMP);
        } else if (dump) {
            vx = u.x + RANDOM.nextGaussian() * DUMP_DRIFT;
            vy = u.y + RANDOM.nextGaussian() * DUMP_DRIFT;
            vz = u.z + RANDOM.nextGaussian() * DUMP_DRIFT;
            w = new Vector3f((float) RANDOM.nextGaussian(), (float) RANDOM.nextGaussian(),
                    (float) RANDOM.nextGaussian()).mul(SPIN_DUMP);
        } else {
            float k = kept(def) || kind.live() ? EJECT_HAND : kind.link() != null ? EJECT_LINK : 1;
            float r = k * EJECT_OUT * (0.8F + 0.4F * RANDOM.nextFloat());
            float up = k * EJECT_UP * (0.8F + 0.4F * RANDOM.nextFloat()) * (1 + (float) Math.min(0, out.y));
            float back = k * EJECT_BACK * RANDOM.nextFloat();
            vx = u.x + out.x * r - b.x * back;
            vy = u.y + out.y * r - b.y * back + up;
            vz = u.z + out.z * r - b.z * back;
            w = new Vector3f(b).cross(o).normalize(SPIN_YAW * (0.8F + 0.4F * RANDOM.nextFloat()))
                    .fma(SPIN_TUMBLE * (RANDOM.nextFloat() * 2 - 1), o);
        }
        if (kind.link() == null) lastEjectV = new Vec3(vx - u.x, vy - u.y, vz - u.z);
        Vector3f v = new Vector3f((float) vx, (float) vy, (float) vz);
        ParticleStyle style = ParticleBuffer.getInstance().style(CaseKind.style());
        float radius = kind.radius() * kind.scale();
        ParticleCollision.Contact c = ParticleCollision.predict(LevelContactProbe.of(level), style, at.x, at.y, at.z,
                v.x, v.y, v.z, CaseKind.LIFE, radius);
        int look = ParticleLook.lit(level, at.x, at.y, at.z, ParticleLook.WHITE);
        if (!CaseFlight.launch(kind, style, at.x, at.y, at.z, v, new Quaternionf().rotationTo(0, 1, 0, b.x, b.y, b.z),
                w, c)) {
            em.spawn(LevelContactProbe.of(level), at.x, at.y, at.z, vx, vy, vz, CaseKind.LIFE, kind.scale(),
                    CaseFlight.phase(v.x, v.z, b), 1, radius, look);
        }
        if (def.effects().ejectSmoke() && kind.link() == null) {
            ejectSmokes++;
            FxWorld.emitter(FxKind.SMOKE, port.x, port.y, port.z).spawn(port.x, port.y, port.z,
                    u.x + out.x * 0.4, u.y + out.y * 0.4 + 0.2, u.z + out.z * 0.4, 0.6F + 0.3F * RANDOM.nextFloat(),
                    0.25F, RANDOM.nextFloat() * 6.2832F, 1, look);
        }
        // a link lands with its case's sound
        if (!c.hits() || kind.link() != null) {
            return;
        }
        ParticleCollision.positionAt(style, V.zero(), v, c, c.contactAge(), V);
        SoundSpec s = casingSound(level, def, at.x + V.x, at.y + V.y, at.z + V.z);
        if (s == null) {
            return;
        }
        GunAudio.atTime(GunAudio.Kind.CASING, GunAudio.point(s, at.x + V.x, at.y + V.y, at.z + V.z),
                GunAudio.now(pt) + c.contactAge(), !FxProbe.PROBE.log ? "" : String.format(Locale.ROOT,
                        "contact=%.4f from=%.3f,%.3f,%.3f v=%.3f,%.3f,%.3f", c.contactAge(), at.x, at.y, at.z, vx, vy,
                        vz));
    }

    /** {@code casing.<surface>} > built-in calibre x surface clip > {@code casing}; surface under {@code (x, y, z)}. */
    @Nullable
    private static SoundSpec casingSound(ClientLevel level, GunDef def, double x, double y, double z) {
        CasingSurface surface = CasingSurface.of(level, BlockPos.containing(x, y - 0.06, z));
        SoundSpec s = def.sounds().get("casing." + surface.key());
        if (s != null) {
            return s;
        }
        CasingSound set = CasingSound.of(def);
        return set == null ? def.sounds().get("casing")
                : new SoundSpec(set.event(surface.key()), 0.5F, 1, 0.05F, 14, 0);
    }

    static void onTick() {
        ticks++;
        if ((ticks & 255) == 0) {
            FOULING.values().removeIf(f -> f.level - FOUL_DECAY * (ticks - f.tick) <= 0);
        }
        if (PENDING.isEmpty()) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        var it = PENDING.int2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            var en = it.next();
            Pending p = en.getValue();
            if (ticks - p.flashTick > PENDING_TICKS) {
                p.flashes = 0;
                p.rounds.clear();
            }
            Entity e = level == null ? null : level.getEntity(en.getIntKey());
            while (!p.cases.isEmpty() && ticks - p.cases.peek().tick > PENDING_TICKS) {
                fallback(e, p.def, p.cases.poll());
            }
            if (p.flashes == 0 && p.cases.isEmpty() && p.rounds.isEmpty()) {
                it.remove();
            }
        }
    }

    /** Undrawn case: sound at the feet, pack {@code delay} after its shot. */
    private static void fallback(@Nullable Entity e, GunDef def, Case c) {
        if (c.kind.link() != null) return;
        ClientLevel level = Minecraft.getInstance().level;
        SoundSpec s = e == null || level == null ? null : casingSound(level, def, e.getX(), e.getY(), e.getZ());
        if (s == null) {
            return;
        }
        FxProbe.PROBE.fallbacks++;
        GunAudio.at(GunAudio.Kind.CASING, s, e.getX(), e.getY(), e.getZ(),
                Math.max(0, s.delay() - (ticks - c.tick) / 20F));
    }

    public static void onFrame(RenderFrameEvent.Post e) {
        if (captureFrames == 0 || --captureFrames > 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        String name = FxProbe.PROBE.captureFlash;
        FxProbe.PROBE.captureFlash = null;
        Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), c -> {
        });
        captured = new File(mc.gameDirectory, "screenshots/" + name).getAbsolutePath();
    }

    static void reset() {
        PENDING.clear();
        BREECHES.clear();
        CaseFlight.reset();
        BarrelHeatFx.reset();
    }
}
