package com.wf.mineassault.aim;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.gun.GunState;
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

    /** Grip: moving x {@code MOVING_*}. */
    static final float MOVING_SCALE = 1.2F, MOVING_STRETCH = 1.3F;
    /** Flip return stretch by posture / rest (< 1 => quicker). */
    static final float KNEEL_STRETCH = 0.9F, PRONE_STRETCH = 0.8F, REST_STRETCH = 0.75F;

    /** One-handed penalties: recoil scale, flip stretch, extra yaw, cone, sway. */
    public record OneHand(float scale, float stretch, float yaw, float cone, float sway) {
        static final OneHand NONE = new OneHand(1, 1, 1, 1, 1);
        static final OneHand PISTOL = new OneHand(1.6F, 1.8F, 1.3F, 1.6F, 1.3F);
        static final OneHand LONG = new OneHand(2.5F, 3F, 1.8F, 2.5F, 1.8F);
    }

    /** Effective brace ({@link RecoilPhysics#hold}): explicit, {@code pose.hold}, else no {@code butt} role. */
    public static boolean pistolBrace(GunDef def) {
        return RecoilPhysics.hold(def) == GunDef.Brace.PISTOL;
    }

    /** One-hand grip toggle allowed: {@code oneHand}, absent => pistol brace. */
    public static boolean oneHandAllowed(GunDef def) {
        Boolean b = def.mechanics().oneHand();
        return b != null ? b : pistolBrace(def);
    }

    /** Grip toggled one-handed ({@link #oneHandAllowed}), or off hand busy with a pistol brace. */
    public static OneHand oneHand(GunDef def, GunState s, boolean offhandBusy) {
        boolean one = s.oneHand() && oneHandAllowed(def) || offhandBusy && pistolBrace(def);
        return !one ? OneHand.NONE : pistolBrace(def) ? OneHand.PISTOL : OneHand.LONG;
    }

    /** Per-shot factor on both axes from grip quality. */
    public static float gripScale(boolean moving, OneHand hand) {
        return (moving ? MOVING_SCALE : 1) * hand.scale();
    }

    /** Flip time stretch ({@code RecoilRing.shot}): grip, posture, rest. */
    public static float gripStretch(boolean moving, OneHand hand, Posture p, Rest rest) {
        float s = (moving ? MOVING_STRETCH : 1) * hand.stretch();
        s *= switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> KNEEL_STRETCH;
            case PRONE, DOWNED -> PRONE_STRETCH;
        };
        return rest == Rest.NONE ? s : s * REST_STRETCH;
    }

    /** Def prone factors x this, <= 1 (user 2026-12-04: prone too soft). */
    static final float PRONE_EXTRA = 1.3F;
    /** Viewmodel kick + roll prone (Arma CfgWeaponHandling kickVisual prone 1.25). */
    static final float PRONE_KICK = 1.25F;

    public static float pitchFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * brace(r, p, rest);
    }

    public static float yawFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * rest(r, rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> Math.min(1, r.proneYaw() * PRONE_EXTRA);
        };
    }

    /** Pitch share posture x rest leave of the standing unrested climb. */
    public static float brace(GunDef.Recoil r, Posture p, Rest rest) {
        return rest(r, rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> Math.min(1, r.pronePitch() * PRONE_EXTRA);
        };
    }

    /**
     * {@code RecoilRing.shot} visualGain: kick + roll at the standing size whatever posture / rest take off the climb
     * (scaled with it => prone bipod 0.2 of standing, user 2026-12-04 "not enough kick"), x {@link #PRONE_KICK} prone.
     */
    public static float visualGain(float brace, Posture p) {
        return (p == Posture.PRONE || p == Posture.DOWNED ? PRONE_KICK : 1) / Math.max(brace, 0.05F);
    }

    private static float rest(GunDef.Recoil r, Rest rest) {
        return rest == Rest.BIPOD ? r.bipod() : rest == Rest.RESTED ? r.rested() : 1.0F;
    }
}
