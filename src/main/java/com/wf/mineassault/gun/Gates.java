package com.wf.mineassault.gun;

import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.compat.medical.Medical;
import net.minecraft.world.entity.player.Player;

/** Hands gate for fire, timed actions, ADS, co-op, stance requests; both sides. */
public final class Gates {
    private Gates() {
    }

    public static boolean blocked(Player p) {
        return AhfStance.weaponsBlocked(p) || Medical.handsDisabled(p);
    }
}
