package com.wf.mineassault.gun;

import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.compat.medical.Medical;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.world.entity.player.Player;

/** Hands gate for fire, timed actions, ADS, co-op, stance requests; both sides. */
public final class Gates {
    private Gates() {
    }

    public static boolean blocked(Player p) {
        return AhfStance.weaponsBlocked(p) || Medical.handsDisabled(p);
    }

    /** ADS only: active sight is PiP without {@code nvgCompatible} and the wearer's night vision is down. */
    public static boolean adsRefused(Player p, GunDef def, GunState s) {
        return com.wf.wflib.nvg.NvgWorn.down(p) && com.wf.mineassault.attach.Sights.active(def, s).nvgBlocked();
    }
}
