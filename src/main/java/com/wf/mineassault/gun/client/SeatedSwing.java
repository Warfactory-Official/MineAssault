package com.wf.mineassault.gun.client;

import com.wf.wflib.core.api.Hook;
import net.minecraft.client.player.LocalPlayer;

/** Mouse turn on a seated bipod: swing about it; set by {@code stance}. */
public interface SeatedSwing {
    Hook<SeatedSwing> HOOK = Hook.of("mineassault:seated_swing", (p, yaw, pitch) -> false);

    /** Wanted camera angles; true => seated, turn consumed. */
    boolean swing(LocalPlayer p, float yaw, float pitch);
}
