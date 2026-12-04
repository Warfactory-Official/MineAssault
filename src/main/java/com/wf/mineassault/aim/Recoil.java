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

    /** Grip: moving x {@code MOVING_*}, one-handed pistol (off hand busy) x {@code ONE_HAND_*}. */
    static final float MOVING_SCALE = 1.2F, MOVING_STRETCH = 1.3F, ONE_HAND_SCALE = 1.4F, ONE_HAND_STRETCH = 1.5F;
    /** Flip return stretch by posture / rest (< 1 => quicker). */
    static final float KNEEL_STRETCH = 0.9F, PRONE_STRETCH = 0.8F, REST_STRETCH = 0.75F;

    /** Per-shot factor on both axes from grip quality. */
    public static float gripScale(GunDef.Recoil r, boolean moving, boolean offhandBusy) {
        return (moving ? MOVING_SCALE : 1) * (oneHanded(r, offhandBusy) ? ONE_HAND_SCALE : 1);
    }

    /** Flip time stretch ({@code RecoilRing.shot}): grip, posture, rest. */
    public static float gripStretch(GunDef.Recoil r, boolean moving, boolean offhandBusy, Posture p, Rest rest) {
        float s = (moving ? MOVING_STRETCH : 1) * (oneHanded(r, offhandBusy) ? ONE_HAND_STRETCH : 1);
        s *= switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> KNEEL_STRETCH;
            case PRONE, DOWNED -> PRONE_STRETCH;
        };
        return rest == Rest.NONE ? s : s * REST_STRETCH;
    }

    private static boolean oneHanded(GunDef.Recoil r, boolean offhandBusy) {
        return offhandBusy && r.physics().brace() == GunDef.Brace.PISTOL;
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
