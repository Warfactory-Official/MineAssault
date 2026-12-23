package com.wf.mineassault.gun.client;

import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.PoseClip;
import net.minecraft.client.player.LocalPlayer;

/** Own gun lies in the ragdoll's hand while a full rig pose owns the body; back in the viewmodel once it fades. */
final class FloorGun {
    private static final double[][] POSE = new double[PoseClip.LEFT_LEG + 1][PoseClip.CHANNELS];
    private static boolean floored;

    private FloorGun() {
    }

    /** Once per tick; true on the tick the viewmodel returns. */
    static boolean returns(LocalPlayer p) {
        boolean was = floored;
        floored = AhfHooks.rigPosed(p)
                && AhfHooks.rigPose(p, 1.0F, p.getX(), p.getY(), p.getZ(), p.yBodyRot, POSE) >= 1.0;
        return was && !floored;
    }
}
