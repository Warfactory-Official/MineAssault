package com.wf.mineassault.gun.client;

import com.wf.wflib.core.api.Hook;
import net.minecraft.client.player.LocalPlayer;

/** Lowest pitch (highest look up) the posture allows, degrees; set by {@code stance}. */
public interface LookFloor {
    Hook<LookFloor> HOOK = Hook.of("mineassault:look_floor", p -> -90);

    float floor(LocalPlayer p);

    /** After a mouse turn from pitch {@code before}: no further up than the floor (past it already => held there). */
    static void limit(LocalPlayer p, float before) {
        float min = Math.min(before, HOOK.get().floor(p));
        if (p.getXRot() < min) {
            p.xRotO += min - p.getXRot();
            p.setXRot(min);
        }
    }
}
