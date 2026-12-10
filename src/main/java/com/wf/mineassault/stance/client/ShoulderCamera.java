package com.wf.mineassault.stance.client;

import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.StanceState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/** Third-person rear pivot shifted right by {@code clamp(lean + side, -1, 1)}: opposed lean and step cancel. */
public final class ShoulderCamera {
    /** Pivot shift at full lean or step, blocks; on top of the leaned eye. */
    static final double SHIFT = 0.6;
    /** Kept off the wall the shift meets, blocks; vanilla zoom clip margin is 0.1. */
    static final double MARGIN = 0.2;

    private ShoulderCamera() {
    }

    /** {@code left}: camera left axis. Wall => shift shortened, never through it. */
    public static Vec3 pivot(Player p, Vec3 pivot, Vector3fc left, float pt) {
        StanceState s = AhfStance.get(p);
        if (s == null) {
            return pivot;
        }
        double k = Mth.clamp(s.lean(pt) + s.sideAmount(pt), -1.0, 1.0) * SHIFT;
        if (k == 0.0) {
            return pivot;
        }
        Vec3 dir = new Vec3(-left.x(), -left.y(), -left.z()).scale(Math.signum(k));
        double len = Math.abs(k);
        BlockHitResult hit = p.level().clip(new ClipContext(pivot, pivot.add(dir.scale(len + MARGIN)),
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, p));
        double allowed = hit.getType() == HitResult.Type.MISS ? len
                : Math.min(len, Math.max(0.0, hit.getLocation().distanceTo(pivot) - MARGIN));
        return pivot.add(dir.scale(allowed));
    }
}
