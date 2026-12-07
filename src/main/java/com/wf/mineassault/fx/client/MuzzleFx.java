package com.wf.mineassault.fx.client;

import com.wf.gemrender.particle.*;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.fx.CasingSound;
import com.wf.mineassault.fx.debug.FxProbe;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.api.Casing;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.fx.api.WFLights;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.util.ArrayDeque;
import java.util.HashMap;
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
    static final int MAX_CASES = 16;
    /** Queued flashes per shooter (> 1 shot per frame). */
    static final int MAX_FLASHES = 2;
    /** Ejection speed (blocks/s) along `eject` +X / world up (scaled 1 + min(0, out.y)) / back. */
    static final float EJECT_OUT = 2.2F;
    static final float EJECT_UP = 1.8F;
    static final float EJECT_BACK = 0.4F;
    /** Launch speed factor of a {@link #kept} case: flicked by a hand-worked action, not the gas / recoil cycle. */
    static final float EJECT_HAND = 0.6F;
    /** Cylinder dump: s between cases, spawn scatter (blocks, sigma) about EJECT, launch speed sigma (blocks/s). */
    static final float DUMP_STAGGER = 0.03F;
    static final double DUMP_SPREAD = 0.008, DUMP_DRIFT = 0.25;
    /** Case start behind `eject` along -X (m): bore side of the port, hidden by the receiver. */
    static final double CHAMBER_INSET = 0.02;
    /** Case spin (rad/s): mouth-out about bore x out; tumble about out (uniform +-); dumped, per axis sigma. */
    static final float SPIN_YAW = 30, SPIN_TUMBLE = 10, SPIN_DUMP = 3;

    /**
     * {@code at}: client seconds, not before (manual cycle cue); {@code tick}: fallback clock start. {@code dump}:
     * dropped out of an open cylinder, not flung from a port.
     */
    private record Case(FxKind kind, float at, long tick, boolean dump) {
    }

    private record Breech(int shooter, ResourceLocation weapon) {
    }

    private static final class Pending {
        GunDef def;
        @Nullable
        Preset flash;
        int flashes;
        long flashTick;
        final ArrayDeque<Case> cases = new ArrayDeque<>(2);
    }

    private static final Int2ObjectOpenHashMap<Pending> PENDING = new Int2ObjectOpenHashMap<>();
    /** Kept case of the last shot per shooter + weapon (host vs underbarrel), ejected at {@link #release}. */
    private static final HashMap<Breech, FxKind> CHAMBERED = new HashMap<>();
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

    /** A shot: flash + its case, kept in the breech for manual or open + internal feed (launchers), else ejected. */
    public static void shot(Entity shooter, GunDef def, GunState s, Casing casing) {
        FxProbe.PROBE.shotCalls++;
        Pending p = PENDING.computeIfAbsent(shooter.getId(), k -> new Pending());
        p.def = def;
        p.flash = preset(def, s);
        p.flashes = p.flash == null ? 0 : Math.min(p.flashes + 1, MAX_FLASHES);
        p.flashTick = ticks;
        FxKind k = FxKind.of(casing);
        if (kept(def)) {
            CHAMBERED.put(new Breech(shooter.getId(), def.id()), k);
        } else if (k != null) {
            float delay = def.effects().ejectDelay();
            queue(shooter, p, new Case(k, GunFx.latest() + delay, ticks + Math.round(delay * 20), false));
        }
    }

    /** Case kept in the breech until a hand opens it ({@link #release}). */
    static boolean kept(GunDef def) {
        return def.action() == GunDef.Action.MANUAL
                || def.action() == GunDef.Action.OPEN && GunLogic.internalFeed(def);
    }

    private static void queue(Entity shooter, Pending p, Case c) {
        if (p.cases.size() >= MAX_CASES) {
            fallback(shooter, p.def, p.cases.poll());
        }
        p.cases.add(c);
    }

    /**
     * Breech opened (cycle, load) at client second {@code at}: the last shot's kept case; cylinder: {@code cylinder}
     * cases ({@link GunState#spent}) dumped, staggered {@link #DUMP_STAGGER}.
     */
    public static void release(Entity shooter, GunDef def, float at, int cylinder) {
        FxKind k = CHAMBERED.remove(new Breech(shooter.getId(), def.id()));
        if (k == null) {
            return;
        }
        Pending p = PENDING.computeIfAbsent(shooter.getId(), i -> new Pending());
        p.def = def;
        at += def.effects().ejectDelay();
        boolean dump = GunLogic.cylinder(def);
        for (int i = 0, n = dump ? cylinder : 1; i < n; i++) {
            float t = at + i * DUMP_STAGGER;
            queue(shooter, p, new Case(k, t, ticks + Math.round((t - GunFx.now(0)) * 20), dump));
        }
    }

    /** Live round thrown by a cycle at client second {@code at}. TODO: live-round model; drawn as its spent case. */
    public static void ejectLive(Entity shooter, GunDef def, float at, Casing casing) {
        FxKind k = FxKind.of(casing);
        if (k == null) {
            return;
        }
        Pending p = PENDING.computeIfAbsent(shooter.getId(), i -> new Pending());
        p.def = def;
        at += def.effects().ejectDelay();
        queue(shooter, p, new Case(k, at, ticks + Math.round((at - GunFx.now(0)) * 20), false));
    }

    /**
     * Shooter drawn this frame holding {@code def} in state {@code s}: sockets world-space ({@code muzzle}/{@code eject}
     * null => none), shot axis, `eject` +X world unit.
     */
    public static void drawn(Entity shooter, GunDef def, GunState s, @Nullable Vec3 muzzle, @Nullable Vec3 eject,
                             Vec3 dir, Vec3 out, float pt) {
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
        if (eject != null) {
            float now = GunFx.now(pt);
            while (!p.cases.isEmpty() && now >= p.cases.peek().at) {
                Case c = p.cases.poll();
                eject(level, p.def, c.kind, c.dump, eject, muzzle, dir, out, u, pt);
            }
        }
        if (p.flashes == 0 && p.cases.isEmpty()) {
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
     * Case from the chamber ({@code at} less {@link #CHAMBER_INSET} along {@code out}), mouth to the muzzle, spun
     * mouth-out about {@code bore x out} ({@link #SPIN_YAW}) + tumble about {@code out}; {@link CaseFlight} until its
     * first contact.
     */
    static void eject(ClientLevel level, GunDef def, FxKind kind, boolean dump, Vec3 at, @Nullable Vec3 muzzle, Vec3 d,
                      Vec3 out, Vec3 u, float pt) {
        Vector3f o = new Vector3f((float) out.x, (float) out.y, (float) out.z);
        Vector3f b = muzzle == null ? new Vector3f((float) d.x, (float) d.y, (float) d.z)
                : new Vector3f((float) (muzzle.x - at.x), (float) (muzzle.y - at.y), (float) (muzzle.z - at.z));
        b.fma(-b.dot(o), o).normalize();
        Vec3 port = at;
        if (dump) {
            at = at.add(RANDOM.nextGaussian() * DUMP_SPREAD, RANDOM.nextGaussian() * DUMP_SPREAD,
                    RANDOM.nextGaussian() * DUMP_SPREAD);
        } else {
            at = at.subtract(out.scale(CHAMBER_INSET));
        }
        ParticleEmitter em = FxWorld.emitter(kind, at.x, at.y, at.z);
        if (em == null) {
            return;
        }
        FxProbe.PROBE.casings++;
        lastEject = at;
        double vx, vy, vz;
        Vector3f w;
        if (dump) {
            vx = u.x + RANDOM.nextGaussian() * DUMP_DRIFT;
            vy = u.y + RANDOM.nextGaussian() * DUMP_DRIFT;
            vz = u.z + RANDOM.nextGaussian() * DUMP_DRIFT;
            w = new Vector3f((float) RANDOM.nextGaussian(), (float) RANDOM.nextGaussian(),
                    (float) RANDOM.nextGaussian()).mul(SPIN_DUMP);
        } else {
            float k = kept(def) ? EJECT_HAND : 1;
            float r = k * EJECT_OUT * (0.8F + 0.4F * RANDOM.nextFloat());
            float up = k * EJECT_UP * (0.8F + 0.4F * RANDOM.nextFloat()) * (1 + (float) Math.min(0, out.y));
            float back = k * EJECT_BACK * RANDOM.nextFloat();
            vx = u.x + out.x * r - b.x * back;
            vy = u.y + out.y * r - b.y * back + up;
            vz = u.z + out.z * r - b.z * back;
            w = new Vector3f(b).cross(o).normalize(SPIN_YAW * (0.8F + 0.4F * RANDOM.nextFloat()))
                    .fma(SPIN_TUMBLE * (RANDOM.nextFloat() * 2 - 1), o);
        }
        lastEjectV = new Vec3(vx - u.x, vy - u.y, vz - u.z);
        Vector3f v = new Vector3f((float) vx, (float) vy, (float) vz);
        ParticleStyle style = ParticleBuffer.getInstance().style(kind.style());
        float radius = kind.radius * FxKind.CASING_SCALE;
        ParticleCollision.Contact c = ParticleCollision.predict(LevelContactProbe.of(level), style, at.x, at.y, at.z,
                v.x, v.y, v.z, FxKind.CASING_LIFE, radius);
        int look = ParticleLook.lit(level, at.x, at.y, at.z, ParticleLook.WHITE);
        if (!CaseFlight.launch(kind, style, at.x, at.y, at.z, v, new Quaternionf().rotationTo(0, 1, 0, b.x, b.y, b.z),
                w, c)) {
            em.spawn(LevelContactProbe.of(level), at.x, at.y, at.z, vx, vy, vz, FxKind.CASING_LIFE,
                    FxKind.CASING_SCALE, CaseFlight.phase(v.x, v.z, b), 1, radius, look);
        }
        if (def.effects().ejectSmoke()) {
            ejectSmokes++;
            FxWorld.emitter(FxKind.SMOKE, port.x, port.y, port.z).spawn(port.x, port.y, port.z,
                    u.x + out.x * 0.4, u.y + out.y * 0.4 + 0.2, u.z + out.z * 0.4, 0.6F + 0.3F * RANDOM.nextFloat(),
                    0.25F, RANDOM.nextFloat() * 6.2832F, 1, look);
        }
        if (!c.hits()) {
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
            }
            Entity e = level == null ? null : level.getEntity(en.getIntKey());
            while (!p.cases.isEmpty() && ticks - p.cases.peek().tick > PENDING_TICKS) {
                fallback(e, p.def, p.cases.poll());
            }
            if (p.flashes == 0 && p.cases.isEmpty()) {
                it.remove();
            }
        }
    }

    /** Undrawn case: sound at the feet, pack {@code delay} after its shot. */
    private static void fallback(@Nullable Entity e, GunDef def, Case c) {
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
        CHAMBERED.clear();
        CaseFlight.reset();
        BarrelHeatFx.reset();
    }
}
