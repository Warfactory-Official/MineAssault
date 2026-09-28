package com.wf.mineassault.aim;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;

/** Linear ADS ramp; owner and server alike. */
public final class AdsRamp {
    private AdsRamp() {
    }

    /** Def + attachments, slowed by load and fatigue. */
    public static float seconds(GunDef def, GunState gs, float load, float fatigue) {
        return Stats.eval(gs, Stat.ADS_TIME, def.ads().time()) * (1 + 0.5F * Math.min(load, Sway.LOAD_CAP))
                * (1 + 0.5F * fatigue);
    }

    /** Progress per tick. */
    public static float step(GunDef def, GunState gs, float load, float fatigue) {
        return 1 / (seconds(def, gs, load, fatigue) * 20);
    }
}
