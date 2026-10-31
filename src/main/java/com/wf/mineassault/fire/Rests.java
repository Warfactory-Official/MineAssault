package com.wf.mineassault.fire;

import com.norwood.ahf.stance.Rest;
import com.wf.wflib.core.api.Hook;
import net.minecraft.world.entity.player.Player;

/** Rest the shooter's stance supports now; set by {@code stance}. */
public interface Rests {
    Hook<Rests> SOLVER = Hook.of("mineassault:rest", (p, bipodWanted) -> Rest.NONE);

    Rest target(Player p, boolean bipodWanted);
}
