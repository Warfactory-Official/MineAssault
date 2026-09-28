package com.wf.mineassault.stance;

import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.item.GunItem;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Weapon rest; one function both sides (owner predicts, server validates). */
public final class RestLogic {
    /** Forend samples along the horizontal look, blocks from the eye. */
    static final double[] REACH = {0.6, 0.9};
    /** Forend below the eye. */
    static final double GUN_DROP = 0.15;
    /** Rest surface window around the forend: {@code [drop - DOWN, drop + UP]}. */
    static final double WINDOW_UP = 0.05;
    static final double WINDOW_DOWN = 0.4;
    static final float MAX_PITCH = 45;

    private RestLogic() {
    }

    /** A block top under the forend (window, not inside a block); never while lying (prone is its own support). */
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
        for (double d : REACH) {
            double x = eye.x + dx * d;
            double z = eye.z + dz * d;
            double y = eye.y - GUN_DROP;
            BlockHitResult hit = level.clip(new ClipContext(new Vec3(x, y + WINDOW_UP, z), new Vec3(x, y - WINDOW_DOWN, z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.BLOCK && !hit.isInside() && hit.getDirection() == Direction.UP) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasBipod(Player p) {
        return p.getMainHandItem().getItem() instanceof GunItem g && g.def().bipod();
    }

    /** Rest the owner requests: BIPOD if wanted, fitted and supported (rested or lying). */
    public static Rest target(Player p, boolean bipodWanted, boolean lying) {
        boolean rested = !lying && rested(p);
        return bipodWanted && hasBipod(p) && (rested || lying) ? Rest.BIPOD : rested ? Rest.RESTED : Rest.NONE;
    }
}
