package com.wf.mineassault.client.fx;

import com.wf.gemrender.particle.LevelContactProbe;
import com.wf.gemrender.particle.ParticleBuffer;
import com.wf.gemrender.particle.ParticleCollision;
import com.wf.gemrender.particle.ParticleEmitter;
import com.wf.gemrender.particle.ParticleLook;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.RoundDef;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.Locale;

/**
 * Muzzle flash, smoke, sparks and spent cases on GemRender particles, spawned where the gun is drawn: first person
 * from the hand pass ({@code ViewmodelRenderer}), others from the item render ({@code PackItemAppearance}). A shot
 * waits in {@link #PENDING} for the next draw of its shooter; undrawn for {@link #PENDING_TICKS} => dropped, casing
 * sound from the shooter's feet (pack {@code casing.delay}). Client thread.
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
    static final int PENDING_TICKS = 3;
    /** Ejection speed (blocks/s) along gun right / up / back. */
    static final float EJECT_RIGHT = 2.2F;
    static final float EJECT_UP = 1.8F;
    static final float EJECT_BACK = 0.4F;

    private static final class Pending {
        GunDef def;
        @Nullable
        Preset flash;
        /** Null: none (or already spawned). */
        @Nullable
        FxKind casing;
        /** Client seconds; casing not before (manual cycle cue). */
        float casingAt;
        long tick;
    }

    private static final Int2ObjectOpenHashMap<Pending> PENDING = new Int2ObjectOpenHashMap<>();
    /** Manual action: case of the last shot, ejected at {@code cycle}. */
    private static final Int2ObjectOpenHashMap<FxKind> CHAMBERED = new Int2ObjectOpenHashMap<>();
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Vector3f V = new Vector3f();
    private static long ticks;
    /** Harness counters: flashes, casings spawned; casings played by fallback. */
    static int flashes;
    static int casings;
    static int fallbacks;
    /** Harness: spawn time (flash + smoke + sparks, casings), ns. */
    static long nanos;
    /** Harness: last flash and casing spawn points. */
    static Vec3 lastFlash = Vec3.ZERO;
    static Vec3 lastEject = Vec3.ZERO;

    private MuzzleFx() {
    }

    /** Preset of a shot in state {@code s}: fitted attachments' {@code suppressor} / {@code hideFlash}. */
    @Nullable
    static Preset preset(GunDef def, GunState s) {
        boolean suppressor = false;
        boolean hider = false;
        for (Holder<Item> a : s.attachments().values()) {
            if (a.value() instanceof AttachmentItem ai) {
                suppressor |= ai.def().suppressor();
                hider |= ai.def().hideFlash();
            }
        }
        return preset(def, suppressor, hider);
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

    /** A shot: flash + (open / closed action) its case. */
    public static void shot(Entity shooter, GunDef def, GunState s, RoundDef.Casing casing) {
        Pending p = PENDING.computeIfAbsent(shooter.getId(), k -> new Pending());
        p.def = def;
        p.flash = preset(def, s);
        p.tick = ticks;
        FxKind k = FxKind.of(casing);
        if (def.action() == GunDef.Action.MANUAL) {
            CHAMBERED.put(shooter.getId(), k);
        } else {
            p.casing = k;
            p.casingAt = GunFx.now(0);
        }
    }

    /** Manual cycle cue at client second {@code at}: the last shot's case. */
    public static void cycle(Entity shooter, GunDef def, float at) {
        FxKind k = CHAMBERED.remove(shooter.getId());
        if (k == null) {
            return;
        }
        Pending p = PENDING.computeIfAbsent(shooter.getId(), i -> new Pending());
        p.def = def;
        p.casing = k;
        p.casingAt = at;
        p.tick = ticks + Math.round((at - GunFx.now(0)) * 20);
    }

    /**
     * Shooter drawn this frame holding {@code def} in state {@code s}: sockets world-space ({@code muzzle}/{@code eject}
     * null => none), shot axis, gun right.
     */
    public static void drawn(Entity shooter, GunDef def, GunState s, @Nullable Vec3 muzzle, @Nullable Vec3 eject,
                             Vec3 dir, Vec3 right, float pt) {
        ClientLevel level = FxWorld.currentLevel();
        if (level == null) {
            return;
        }
        long t0 = System.nanoTime();
        // Grounded players carry -0.0784 y per tick of gravity they never fall by.
        Vec3 m = shooter.getDeltaMovement();
        Vec3 u = new Vec3(m.x, shooter.onGround() ? 0 : m.y, m.z).scale(20);
        if (GunFx.forceFlash && muzzle != null) {
            Preset f = preset(def, s);
            if (f != null) {
                flash(level, new Preset(f.size, f.life, f.petals, 0, 0, f.tint), muzzle, dir, u);
            }
        }
        Pending p = PENDING.get(shooter.getId());
        if (p == null) {
            nanos += System.nanoTime() - t0;
            return;
        }
        if (p.flash != null && muzzle != null) {
            flash(level, p.flash, muzzle, dir, u);
            p.flash = null;
        }
        if (p.casing != null && eject != null && GunFx.now(pt) >= p.casingAt) {
            eject(level, p.def, p.casing, eject, dir, right, u, pt);
            p.casing = null;
        }
        if (p.flash == null && p.casing == null) {
            PENDING.remove(shooter.getId());
        }
        nanos += System.nanoTime() - t0;
    }

    static void flash(ClientLevel level, Preset f, Vec3 at, Vec3 d, Vec3 u) {
        flashes++;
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
        for (int i = 0; i < f.smoke; i++) {
            double s = 0.6 + RANDOM.nextFloat();
            smoke.spawn(at.x + d.x * 0.06, at.y + d.y * 0.06, at.z + d.z * 0.06,
                    u.x + d.x * s + RANDOM.nextGaussian() * 0.2, u.y + d.y * s + 0.15 + RANDOM.nextGaussian() * 0.2,
                    u.z + d.z * s + RANDOM.nextGaussian() * 0.2, 1.2F + RANDOM.nextFloat(),
                    0.6F + 0.4F * RANDOM.nextFloat(), RANDOM.nextFloat() * 6.2832F, 1, look);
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

    static void eject(ClientLevel level, GunDef def, FxKind kind, Vec3 at, Vec3 d, Vec3 right, Vec3 u, float pt) {
        ParticleEmitter em = FxWorld.emitter(kind, at.x, at.y, at.z);
        if (em == null) {
            return;
        }
        casings++;
        lastEject = at;
        float r = EJECT_RIGHT * (0.8F + 0.4F * RANDOM.nextFloat());
        float up = EJECT_UP * (0.8F + 0.4F * RANDOM.nextFloat());
        float back = EJECT_BACK * RANDOM.nextFloat();
        double vx = u.x + right.x * r - d.x * back;
        double vy = u.y + right.y * r - d.y * back + up;
        double vz = u.z + right.z * r - d.z * back;
        ParticleCollision.Contact c = em.spawn(LevelContactProbe.of(level), at.x, at.y, at.z, vx, vy, vz,
                FxKind.CASING_LIFE, FxKind.CASING_SCALE, (RANDOM.nextFloat() - 0.5F) * 0.8F, 1,
                kind.radius * FxKind.CASING_SCALE,
                ParticleLook.lit(level, at.x, at.y, at.z, ParticleLook.WHITE));
        GunDef.Sound s = def.sounds().get("casing");
        if (s == null || !c.hits()) {
            return;
        }
        ParticleCollision.positionAt(ParticleBuffer.getInstance().style(kind.style()), V.zero(),
                new Vector3f((float) vx, (float) vy, (float) vz), c, c.contactAge(), V);
        GunAudio.atTime(GunAudio.Kind.CASING, GunAudio.point(s, at.x + V.x, at.y + V.y, at.z + V.z),
                GunAudio.now(pt) + c.contactAge(), !GunAudio.log ? "" : String.format(Locale.ROOT,
                        "contact=%.4f from=%.3f,%.3f,%.3f v=%.3f,%.3f,%.3f", c.contactAge(), at.x, at.y, at.z, vx, vy,
                        vz));
    }

    static void onTick() {
        ticks++;
        if (PENDING.isEmpty()) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        var it = PENDING.int2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            var en = it.next();
            Pending p = en.getValue();
            if (ticks - p.tick <= PENDING_TICKS) {
                continue;
            }
            it.remove();
            Entity e = level == null ? null : level.getEntity(en.getIntKey());
            GunDef.Sound s = p.def.sounds().get("casing");
            if (p.casing != null && e != null && s != null) {
                fallbacks++;
                GunAudio.at(GunAudio.Kind.CASING, s, e.getX(), e.getY(), e.getZ(),
                        Math.max(0, s.delay() - PENDING_TICKS / 20F));
            }
        }
    }

    static void reset() {
        PENDING.clear();
        CHAMBERED.clear();
    }
}
