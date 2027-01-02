package com.wf.mineassault.aim;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.gun.Weights;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;

/** Linear ADS ramp; owner and server alike. */
public final class AdsRamp {
    /** Shouldering factor: {@code BASE + PER_KG x loaded kg}, x length past {@link Sway#GUN_REF_LEVER_M}. */
    static final float BASE = 1.4F, PER_KG = 0.2F, LENGTH_GAIN = 0.3F;

    private AdsRamp() {
    }

    /** {@code loadedKg}: gun + attachments + magazine + rounds; {@code leverM}: {@link GunDef#swayLeverM}. */
    static float handling(float loadedKg, float leverM) {
        return (BASE + PER_KG * loadedKg) * (1 + LENGTH_GAIN * Math.max(leverM / Sway.GUN_REF_LEVER_M - 1, 0));
    }

    /** Def + attachments, slowed by weight and length of the gun, load and fatigue. */
    public static float seconds(GunDef def, GunState gs, float load, float fatigue) {
        return Stats.eval(gs, Stat.ADS_TIME, def.ads().time())
                * handling((float) Weights.gun(def, gs), def.swayLeverM()) * (1 + 0.5F * Math.min(load, Sway.LOAD_CAP))
                * (1 + 0.5F * fatigue);
    }

    /** Progress per tick. */
    public static float step(GunDef def, GunState gs, float load, float fatigue) {
        return 1 / (seconds(def, gs, load, fatigue) * 20);
    }
}
