package com.wf.mineassault.gun.client;

import com.wf.wflib.core.api.Hook;
import net.minecraft.world.entity.player.Player;

/** Seated bipod rest surface, world y; NaN => not seated. Set by {@code stance}. */
public interface BipodSurface {
    Hook<BipodSurface> HOOK = Hook.of("mineassault:bipod_surface", p -> Double.NaN);

    double y(Player p);
}
