package com.wf.mineassault.camera;

import com.wf.mineassault.pack.def.CameraDef;
import com.wf.wflib.photo.api.Photos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** Server end of the camera: the shutter. The picture itself is WFLib's ({@link Photos}). */
public final class CameraHandling {
    private CameraHandling() {
    }

    /** Fire the camera in the main hand at {@code zoom}; refused while it cools down or when it is not held. */
    public static void fire(ServerPlayer p, float zoom) {
        if (!p.isAlive() || p.isSpectator() || !(p.getMainHandItem().getItem() instanceof CameraItem item)
                || p.getCooldowns().isOnCooldown(item)) {
            return;
        }
        CameraDef def = item.def();
        float z = Float.isFinite(zoom) ? Mth.clamp(zoom, 1.0f, def.zoomMax()) : 1.0f;
        if (Photos.take(p, def.fov() / z)) {
            p.getCooldowns().addCooldown(item, Math.max(1, def.cooldownTicks()));
        }
    }
}
