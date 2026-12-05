package com.wf.mineassault.gun.client;

import com.wf.wflib.core.api.Hook;
import net.minecraft.world.entity.player.Player;

/** What the deploy key does now; set by {@code stance}. */
public interface RestKey {
    Hook<RestKey> HOOK = Hook.of("mineassault:rest_key", p -> Action.NONE);

    enum Action {
        NONE, BIPOD, BRACE, STOW_BIPOD, UNBRACE
    }

    Action action(Player p);
}
