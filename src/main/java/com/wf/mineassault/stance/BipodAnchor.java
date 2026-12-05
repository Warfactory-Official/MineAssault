package com.wf.mineassault.stance;

import com.wf.ahf.stance.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Seated bipod (Arma): feet = pivot on any collider top (block, slab, wall, fence) in the forend window of the
 * posture + level eye ({@link RestLogic#GUN_DROP}, {@link RestLogic#WINDOW_UP} / {@link RestLogic#WINDOW_DOWN});
 * turning swings the body on its arc about the pivot. Both sides; owner moves the body ({@link #turn}), server
 * re-checks ({@link #holds}). Brace (no bipod): same seat, owner only, synced as RESTED (server: passive rest rule),
 * {@link Anchor#brace} limits, {@link #slide} along the support.
 */
public final class BipodAnchor {
    /** Permissible step off the seat floor, blocks (2 carpets, 2 snow layers). */
    public static final double STEP = 0.125;
    /** Swing from the seat yaw, degrees. */
    public static final float YAW_LIMIT = 35;
    /** Pitch from the seat pitch, degrees. */
    public static final float PITCH_LIMIT = 20;
    /** Braced on a block, no bipod: swing / pitch from the seat, degrees. */
    public static final float BRACE_YAW_LIMIT = 8;
    public static final float BRACE_PITCH_LIMIT = 6;
    /** Brace A / D slide along the support, blocks / tick. */
    public static final double BRACE_SLIDE = 0.05;
    /** Feet samples ahead of the body centre, blocks. */
    static final double[] REACH = {0.6, 0.75, 0.9};
    /** Server: body off its arc (knockback, teleport) past this => unseated. */
    static final double DRIFT = 0.25;
    /** Blocked swing: contact found to this fraction of the step. */
    private static final int SEARCH = 10;

    /**
     * {@code floor}: body y when seated; {@code eye}: eye height of the seated posture + level; {@code yawLimit} about
     * {@code yaw}; pitch within {@code [pitchLo, pitchHi]}.
     */
    public record Anchor(Vec3 pivot, double radius, float yaw, double floor, double eye, float yawLimit,
                         float pitchLo, float pitchHi) {
        /** Brace limits; pitch also within {@link RestLogic#MAX_PITCH} (server's RESTED rule). */
        public Anchor brace(float pitch) {
            return new Anchor(pivot, radius, yaw, floor, eye, BRACE_YAW_LIMIT,
                    Math.max(-RestLogic.MAX_PITCH, pitch - BRACE_PITCH_LIMIT),
                    Math.min(RestLogic.MAX_PITCH, pitch + BRACE_PITCH_LIMIT));
        }

        Anchor at(Vec3 p) {
            return new Anchor(p, radius, yaw, floor, eye, yawLimit, pitchLo, pitchHi);
        }
    }

    /** Yaw reached and body position there. */
    public record Turn(float yaw, Vec3 pos) {
    }

    private static final Map<Player, Anchor> CLIENT = new WeakHashMap<>();
    private static final Map<Player, Anchor> SERVER = new WeakHashMap<>();

    private BipodAnchor() {
    }

    private static Map<Player, Anchor> map(Player p) {
        return p.level().isClientSide ? CLIENT : SERVER;
    }

    /** Anchor while the synced rest is BIPOD (seated on first ask, both sides); else dropped. */
    public static @Nullable Anchor get(Player p) {
        StanceState s = AhfStance.get(p);
        if (s == null || s.rest() != Rest.BIPOD) {
            map(p).remove(p);
            return null;
        }
        Anchor a = map(p).get(p);
        if (a == null && (a = seat(p, s.effective(), s.effectiveLevel())) != null) {
            map(p).put(p, a);
        }
        return a;
    }

    public static double eye(Player p, Posture posture, int level) {
        return StanceLogic.dimensions(p, posture, level).eyeHeight();
    }

    /** Null => no collider top in the forend window ahead. */
    public static @Nullable Anchor seat(Player p, Posture posture, int level) {
        return seat(p.level(), p, p.position(), p.getYRot(), p.getXRot(), eye(p, posture, level));
    }

    static @Nullable Anchor seat(Level level, Entity e, Vec3 pos, float yaw, float pitch, double eye) {
        double rad = Math.toRadians(yaw);
        double dx = -Math.sin(rad), dz = Math.cos(rad);
        double forend = pos.y + eye - RestLogic.GUN_DROP;
        for (double d : REACH) {
            Vec3 at = RestLogic.support(level, e, pos.x + dx * d, forend + RestLogic.WINDOW_UP, forend - RestLogic.WINDOW_DOWN,
                    pos.z + dz * d);
            if (at != null) {
                return new Anchor(at, d, yaw, pos.y, eye, YAW_LIMIT, Math.max(-90, pitch - PITCH_LIMIT),
                        Math.min(90, pitch + PITCH_LIMIT));
            }
        }
        return null;
    }

    public static float clampYaw(Anchor a, float yaw) {
        return a.yaw + Mth.clamp(Mth.wrapDegrees(yaw - a.yaw), -a.yawLimit, a.yawLimit);
    }

    public static float clampPitch(Anchor a, float pitch) {
        return Mth.clamp(pitch, a.pitchLo, a.pitchHi);
    }

    /**
     * {@code a} moved {@code d} blocks left (seat frame) with the body at {@code yaw}: support under the new pivot within
     * {@link #STEP} of the old, body placed ({@link #place}); null => off the support or blocked.
     */
    public static @Nullable Slide slide(Entity e, Anchor a, float yaw, double d) {
        double rad = Math.toRadians(a.yaw);
        double x = a.pivot.x + Math.cos(rad) * d, z = a.pivot.z + Math.sin(rad) * d;
        Vec3 at = RestLogic.support(e.level(), e, x, a.pivot.y + STEP, a.pivot.y - STEP, z);
        if (at == null) {
            return null;
        }
        Anchor b = a.at(at);
        Vec3 pos = place(e, b, yaw);
        return pos == null ? null : new Slide(b, pos);
    }

    public record Slide(Anchor anchor, Vec3 pos) {
    }

    /**
     * Body of {@code e} (box at {@code e.position()}) on the arc at {@code yaw}: free of collision and on a floor within
     * {@link #STEP} of the seat floor; null => blocked.
     */
    public static @Nullable Vec3 place(Entity e, Anchor a, float yaw) {
        double rad = Math.toRadians(yaw);
        double x = a.pivot.x + Math.sin(rad) * a.radius, z = a.pivot.z - Math.cos(rad) * a.radius;
        Vec3 at = e.position();
        AABB raised = e.getBoundingBox().move(x - at.x, a.floor + STEP - at.y, z - at.z);
        if (!e.level().noCollision(e, raised.deflate(1e-7))) {
            return null;
        }
        // Undeflated sweep: a deflated box lands 1e-7 inside the floor => onGround false, posture changes refused.
        double fall = Entity.collideBoundingBox(e, new Vec3(0, -2 * STEP, 0), raised, e.level(), List.of()).y;
        return fall <= -2 * STEP + 1e-6 ? null : new Vec3(x, a.floor + STEP + fall, z);
    }

    /** Swing toward {@code yaw} (clamped): blocked => furthest free yaw between the current one and it. */
    public static Turn turn(Entity e, Anchor a, float from, float yaw) {
        float to = clampYaw(a, yaw);
        Vec3 pos = place(e, a, to);
        if (pos != null) {
            return new Turn(to, pos);
        }
        float lo = clampYaw(a, from);
        Vec3 best = place(e, a, lo);
        if (best == null) {
            return new Turn(from, e.position());
        }
        float hi = to;
        for (int i = 0; i < SEARCH; i++) {
            float mid = (lo + hi) / 2;
            Vec3 m = place(e, a, mid);
            if (m != null) {
                lo = mid;
                best = m;
            } else {
                hi = mid;
            }
        }
        return new Turn(lo, best);
    }

    /** Seat still under the pivot, body on its arc, same eye height (posture + level). */
    public static boolean holds(Player p, Anchor a, Posture posture, int level) {
        if (Math.abs(eye(p, posture, level) - a.eye) > 1e-4) {
            return false;
        }
        Vec3 at = RestLogic.support(p.level(), p, a.pivot.x, a.pivot.y + STEP, a.pivot.y - STEP, a.pivot.z);
        if (at == null || Math.abs(at.y - a.pivot.y) > 1e-4) {
            return false;
        }
        double dx = p.getX() - a.pivot.x, dz = p.getZ() - a.pivot.z;
        return Math.abs(Math.sqrt(dx * dx + dz * dz) - a.radius) <= DRIFT
                && Math.abs(p.getY() - a.floor) <= STEP + 1e-4;
    }
}
