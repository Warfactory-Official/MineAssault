package com.wf.mineassault.aim;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.pack.def.GunDef;

/** Per-shot recoil factors on wflib {@code RecoilCurves} / {@code RecoilRing}. */
public final class Recoil {

    private Recoil() {
    }

    /**
     * Per-shot factor on both axes: fatigue (unbraced) x first-shot ramp x {@link WalkSway#air}; {@code gap} s since
     * the previous shot.
     */
    public static float shotScale(GunDef.Recoil r, Rest rest, float fatigue, float gap, float air) {
        GunDef.Human h = r.human();
        float s = (1 + h.fatigue() * Sway.fatigue(rest, fatigue)) * (1 + WalkSway.AIR_RECOIL * air);
        float x = Math.clamp(gap / h.firstSettle(), 0, 1);
        return s * (1 + h.firstExtra() * x * x * (3 - 2 * x));
    }

    public static float pitchFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * rest(r, rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> r.pronePitch();
        };
    }

    public static float yawFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * rest(r, rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> r.proneYaw();
        };
    }

    private static float rest(GunDef.Recoil r, Rest rest) {
        return rest == Rest.BIPOD ? r.bipod() : rest == Rest.RESTED ? r.rested() : 1.0F;
    }
}
