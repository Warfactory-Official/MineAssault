package com.wf.mineassault.gun;

import com.wf.wflib.core.api.OrderedRegistry;
import net.minecraft.world.entity.player.Player;

import java.util.function.Predicate;

/** Gun-blocking work of other systems (co-op barrel change); any true => no fire, no action. */
public final class Busy {
    public static final OrderedRegistry<Predicate<Player>> OTHERS = OrderedRegistry.create("mineassault:busy");

    private Busy() {
    }

    public static boolean others(Player p) {
        for (Predicate<Player> b : OTHERS.values()) {
            if (b.test(p)) {
                return true;
            }
        }
        return false;
    }
}
