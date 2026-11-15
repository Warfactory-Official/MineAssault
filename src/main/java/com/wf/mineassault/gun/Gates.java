package com.wf.mineassault.gun;

import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.aim.Medical;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.nvg.api.NvgWorn;
import net.minecraft.world.entity.player.Player;

/** Hands gate for fire, timed actions, ADS, co-op, stance requests; both sides. Exo arm part critical => locked. */
public final class Gates {
    private Gates() {
    }

    public static boolean blocked(Player p) {
        return AhfStance.weaponsBlocked(p) || Medical.handsDisabled(p) || Exo.triggerLocked(p);
    }

    /** ADS only: active sight is PiP without {@code nvgCompatible} and the wearer's night vision is down. */
    public static boolean adsRefused(Player p, GunDef def, GunState s) {
        return NvgWorn.down(p) && Sights.active(def, s).nvgBlocked();
    }
}
