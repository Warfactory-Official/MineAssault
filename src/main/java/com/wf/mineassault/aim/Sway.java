package com.wf.mineassault.aim;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.wflib.armor.api.exo.ExoStats;
import com.wf.wflib.core.api.Seeded;
import com.wf.wflib.sway.api.PainSway;

/**
 * Weapon sway: offset of the weapon from the camera, degrees {@code [yaw, pitch]} (MC signs: +yaw right,
 * +pitch down). Pure over {@link AimState}, time and seed => server recomputes from synced state.
 */
public final class Sway {
    static final float HIP_DEG = 0.5F;
    static final float ADS_DEG = 0.35F;
    static final float KNEEL = 0.7F;
    static final float PRONE = 0.4F;
    static final float RESTED = 0.35F;
    // TODO: Add bipod anchoring separately; the current Rest.BIPOD behavior only cancels sway.
    static final float BIPOD = 0.0F;
    /** Load = carried / capacity. */
    public static final float LOAD_CAP = 1.5F;
    /** {@link #gun} reference: below => 1 (pistols, carbines unchanged). Loaded kg; lever m. */
    static final float GUN_REF_KG = 4F;
    static final float GUN_REF_LEVER_M = 0.9F;
    /** Fast-breath rate gain; fatigue blends it in. */
    static final float FATIGUE_RATE = 0.8F;
    /** Breathing cycle, Hz, rested stamina. */
    static final double BREATH_HZ = 0.25;
    private static final double TAU = Math.PI * 2;

    private Sway() {
    }

    public static float amplitude(AimState s) {
        return amplitude(s.ads, postureFactor(s.posture, s.crouching), restFactor(s.rest), s.load,
                fatigue(s.rest, s.fatigue), s.tuning) * Math.clamp(s.breathSwayScale, 0, 1) * s.exoSway * s.gun;
    }

    /** Held-gun factor >= 1: {@code loadedKg} incl. mag + attachments; {@code leverM}: {@code GunDef#swayLeverM}. */
    public static float gun(SwayTuning t, float loadedKg, float leverM) {
        return 1 + t.gunMassGain() * Math.max(loadedKg / GUN_REF_KG - 1, 0)
                + t.gunLengthGain() * Math.max(leverM / GUN_REF_LEVER_M - 1, 0);
    }

    /** Braced (RESTED / BIPOD) => 0: stamina moves an unbraced aim only. */
    public static float fatigue(Rest r, float fatigue) {
        return r == Rest.NONE ? fatigue : 0;
    }

    /** Vanilla crouch (AHF STAND) => KNEEL. */
    public static float postureFactor(Posture p, boolean crouching) {
        return switch (p) {
            case STAND -> crouching ? KNEEL : 1.0F;
            case KNEEL -> KNEEL;
            case PRONE, DOWNED -> PRONE;
        };
    }

    /** Posture x rest factor of {@code s}. */
    public static float stanceFactor(AimState s) {
        return postureFactor(s.posture, s.crouching) * restFactor(s.rest);
    }

    public static float restFactor(Rest r) {
        return r == Rest.BIPOD ? BIPOD : r == Rest.RESTED ? RESTED : 1.0F;
    }

    /** Monotone: falls with {@code ads}, rises with {@code load}, {@code fatigue}, {@code postureFactor}, {@code restFactor}. */
    public static float amplitude(float ads, float postureFactor, float restFactor, float load, float fatigue,
                                  SwayTuning t) {
        float a = HIP_DEG + (ADS_DEG - HIP_DEG) * ads;
        return a * postureFactor * restFactor * (1 + t.loadGain() * Math.min(Math.max(load, 0), LOAD_CAP))
                * (1 + t.fatigueGain() * fatigue) * t.scale();
    }

    /**
     * Exo-stabilised {@link #gun}: {@code gun^(1 - k/2)}, {@code k = (1 - exoSway) / MAX_COMP} in [0, 1] => full
     * compensation -> sqrt; no / damaged exo ({@code exoSway >= 1}) -> unchanged.
     */
    public static float gun(float gun, float exoSway) {
        float k = Math.clamp((1 - exoSway) / (float) ExoStats.MAX_COMP, 0, 1);
        return (float) Math.pow(gun, 1 - k / 2);
    }

    /** {@code time}: client clock ticks (fractional). {@link #pattern} x {@link #amplitude} + {@link PainSway#wobble}. */
    public static void sway(AimState s, double time, long seed, float[] out) {
        if (s.rest == Rest.BIPOD) {
            out[0] = out[1] = 0;
            return;
        }
        pattern(fatigue(s.rest, s.fatigue), time, seed, out);
        float a = amplitude(s);
        out[0] *= a;
        out[1] *= a;
        PainSway.wobble(s.pain * s.painAmpDeg, time, seed, out);
    }

    /**
     * Unit sway, |axis| <= 1: figure-eight breath (pitch at twice the yaw rate) blended by {@code fatigue} into a
     * faster breath, plus two slow seeded drifts. Blend, not a rate change: phase stays continuous in fatigue.
     */
    public static void pattern(float fatigue, double time, long seed, float[] out) {
        double t = time / 20.0;
        double slow = TAU * BREATH_HZ * t;
        double fast = slow * (1 + FATIGUE_RATE);
        double f = Math.min(Math.max(fatigue, 0), 1);
        out[0] = (float) (0.7 * ((1 - f) * Math.sin(slow + phase(seed, 0)) + f * Math.sin(fast + phase(seed, 0)))
                + 0.3 * Math.sin(TAU * 0.13 * t + phase(seed, 1)));
        out[1] = (float) (0.6 * ((1 - f) * Math.sin(2 * slow + phase(seed, 2)) + f * Math.sin(2 * fast + phase(seed, 2)))
                + 0.4 * Math.sin(TAU * 0.09 * t + phase(seed, 3)));
    }

    private static double phase(long seed, int i) {
        return TAU * Seeded.unit(seed, 0x5A7, i);
    }

    /** Upper bound of {@code |sway|} per axis. */
    public static float bound(AimState s) {
        return amplitude(s) + s.pain * s.painAmpDeg;
    }
}
