package com.wf.mineassault.stance;

import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.ahf.stance.StanceState;
import com.wf.mineassault.attach.Bipods;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Weapon rest; one function both sides (owner predicts, server validates). */
public final class RestLogic {
    /** Forend below the eye. */
    static final double GUN_DROP = 0.15;
    /** Rest surface window around the forend: {@code [drop - DOWN, drop + UP]}. */
    static final double WINDOW_UP = 0.05;
    static final double WINDOW_DOWN = 0.4;
    static final float MAX_PITCH = 45;
    /** Collision shape reach above its block (walls, fences). */
    private static final double TALL = 0.5;

    private RestLogic() {
    }

    /**
     * A block top under the forend (window, not inside a block, samples = {@link BipodAnchor#REACH}: a brace seat stays
     * rested); never while lying (prone is its own support).
     */
    public static boolean rested(Player p) {
        if (AhfStance.posture(p).lying() || Math.abs(p.getXRot()) > MAX_PITCH) {
            return false;
        }
        return rested(p.level(), p.getEyePosition(), p.getYRot(), p);
    }

    static boolean rested(Level level, Vec3 eye, float yaw, Player p) {
        double rad = Math.toRadians(yaw);
        double dx = -Math.sin(rad);
        double dz = Math.cos(rad);
        for (double d : BipodAnchor.REACH) {
            double x = eye.x + dx * d;
            double z = eye.z + dz * d;
            double y = eye.y - GUN_DROP;
            if (support(level, p, x, y + WINDOW_UP, y - WINDOW_DOWN, z) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Collider top between {@code hi} and {@code lo} at (x, z), not from inside a block. Ray runs {@link #TALL} past
     * {@code lo}: clip tests only blocks the ray enters, wall / fence shapes reach 0.5 above their own.
     */
    static @Nullable Vec3 support(Level level, Entity e, double x, double hi, double lo, double z) {
        BlockHitResult hit = level.clip(new ClipContext(new Vec3(x, hi, z), new Vec3(x, lo - TALL, z),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e));
        return hit.getType() == HitResult.Type.BLOCK && !hit.isInside() && hit.getDirection() == Direction.UP
                && hit.getLocation().y >= lo ? hit.getLocation() : null;
    }

    public static boolean hasBipod(Player p) {
        return p.getMainHandItem().getItem() instanceof GunItem g
                && Bipods.has(g.def(), Guns.state(p.getMainHandItem()));
    }

    /** Rest the owner requests: BIPOD if wanted, fitted and seated ({@link BipodAnchor}); else RESTED / NONE. */
    public static Rest target(Player p, boolean bipodWanted, Posture posture, int level) {
        if (bipodWanted && hasBipod(p) && seated(p, posture, level)) {
            return Rest.BIPOD;
        }
        return !posture.lying() && rested(p) ? Rest.RESTED : Rest.NONE;
    }

    /** {@link #target} at the synced effective posture + level. */
    public static Rest target(Player p, boolean bipodWanted) {
        StanceState s = AhfStance.get(p);
        return s == null ? Rest.NONE : target(p, bipodWanted, s.effective(), s.effectiveLevel());
    }

    /** Brace (no bipod, owner only, synced as RESTED): gun in hand, upright, seat in reach; else null. */
    public static BipodAnchor.@Nullable Anchor brace(Player p, Posture posture, int level) {
        if (!braceable(p, posture)) {
            return null;
        }
        BipodAnchor.Anchor a = BipodAnchor.seat(p, posture, level);
        return a == null ? null : a.brace(p.getXRot());
    }

    public static boolean braceHolds(Player p, BipodAnchor.Anchor a, Posture posture, int level) {
        return braceable(p, posture) && BipodAnchor.holds(p, a, posture, level);
    }

    private static boolean braceable(Player p, Posture posture) {
        return p.getMainHandItem().getItem() instanceof GunItem && !posture.lying() && !AhfStance.posture(p).lying()
                && Math.abs(p.getXRot()) <= MAX_PITCH;
    }

    /** Anchored => it still holds; else a seat in reach. */
    static boolean seated(Player p, Posture posture, int level) {
        BipodAnchor.Anchor a = BipodAnchor.get(p);
        return a != null ? BipodAnchor.holds(p, a, posture, level) : BipodAnchor.seat(p, posture, level) != null;
    }

    /**
     * Deploying: {@code level} if it seats, else the nearest level of {@code posture} that does (support too high or low
     * for this eye); none => {@code level}.
     */
    public static int seatLevel(Player p, Posture posture, int level) {
        if (BipodAnchor.seat(p, posture, level) != null) {
            return level;
        }
        for (int d = 1; d <= posture.maxLevel() - posture.minLevel(); d++) {
            for (int l : new int[]{level + d, level - d}) {
                if (l >= posture.minLevel() && l <= posture.maxLevel() && BipodAnchor.seat(p, posture, l) != null) {
                    return l;
                }
            }
        }
        return level;
    }
}
