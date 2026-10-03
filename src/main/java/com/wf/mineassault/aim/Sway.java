package com.wf.mineassault.aim;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;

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
    /** Amplitude gain per unit load (carried / capacity), load capped at {@link #LOAD_CAP}. */
    static final float LOAD_GAIN = 0.8F;
    public static final float LOAD_CAP = 1.5F;
    static final float FATIGUE_GAIN = 1.5F;
    /** Fast-breath rate gain; fatigue blends it in. */
    static final float FATIGUE_RATE = 0.8F;
    /** Breathing cycle, Hz, rested stamina. */
    static final double BREATH_HZ = 0.25;
    private static final double TAU = Math.PI * 2;

    private Sway() {
    }

    public static float amplitude(AimState s) {
        return amplitude(s.ads, postureFactor(s.posture, s.crouching), restFactor(s.rest), s.load,
                fatigue(s.rest, s.fatigue)) * Math.clamp(s.breathSwayScale, 0, 1);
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
    public static float amplitude(float ads, float postureFactor, float restFactor, float load, float fatigue) {
        float a = HIP_DEG + (ADS_DEG - HIP_DEG) * ads;
        return a * postureFactor * restFactor * (1 + LOAD_GAIN * Math.min(Math.max(load, 0), LOAD_CAP)) * (1 + FATIGUE_GAIN * fatigue);
    }

    /** {@code time}: client clock ticks (fractional). {@link #pattern} x {@link #amplitude} + {@link #pain}. */
    public static void sway(AimState s, double time, long seed, float[] out) {
        if (s.rest == Rest.BIPOD) {
            out[0] = out[1] = 0;
            return;
        }
        pattern(fatigue(s.rest, s.fatigue), time, seed, out);
        float a = amplitude(s);
        out[0] *= a;
        out[1] *= a;
        pain(s.pain * s.painAmpDeg, time, seed, out);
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

    /** Adds the pain wobble of peak {@code deg}. */
    public static void pain(float deg, double time, long seed, float[] out) {
        if (deg > 0) {
            double t = time / 20.0;
            out[0] += (float) (deg * Math.sin(TAU * 0.41 * t + phase(seed, 4)));
            out[1] += (float) (deg * Math.sin(TAU * 0.53 * t + phase(seed, 5)));
        }
    }

    private static double phase(long seed, int i) {
        return TAU * AimMath.unit(seed, 0x5A7, i);
    }

    /** Upper bound of {@code |sway|} per axis. */
    public static float bound(AimState s) {
        return amplitude(s) + s.pain * s.painAmpDeg;
    }
}
