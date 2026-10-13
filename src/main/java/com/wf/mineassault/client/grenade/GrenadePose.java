package com.wf.mineassault.client.grenade;

import net.minecraft.Util;
import net.minecraft.util.Mth;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * First-person grenade keyframes, view space metres (+X right, +Y up, -Z forward), from {@link LocalGrenade}'s
 * channels. Throw: {@code from} (hold or cocked) -> {@link #RELEASE} by {@link #RELEASE_AT}, hidden after, arm drops
 * to {@link #LOWERED}. Channel poses = targets; drawn pose follows them on a critically damped spring (channel resets
 * never jump).
 */
public final class GrenadePose {

    static final Vector3fc LOWERED = new Vector3f(0.18F, -0.62F, -0.30F);
    static final Vector3fc HOLD = new Vector3f(0.17F, -0.22F, -0.40F);
    /** Inside the 70 deg FOV: farther back / out => wind-up leaves the view. */
    static final Vector3fc COCKED = new Vector3f(0.25F, -0.04F, -0.30F);
    static final Vector3fc RELEASE = new Vector3f(0.10F, 0.05F, -0.62F);
    /** Off hand out of view; its pin pull reaches the pin. */
    static final Vector3fc OFF_PARKED = new Vector3f(-0.26F, -0.80F, -0.12F);
    static final Vector3fc OFF_PULLED = new Vector3f(-0.22F, -0.30F, -0.38F);
    static final float RELEASE_AT = 0.35F;
    /** Grenade pitch about view X, rad: cocked tips it back, release forward. */
    static final float PITCH_COCKED = 0.7F;
    static final float PITCH_RELEASE = -0.5F;
    /** Spring rate, rad/s: settles ~4.7/OMEGA s. Throw (to release) stiffer: reads as a snap. */
    static final float OMEGA = 22F;
    static final float OMEGA_THROW = 40F;
    /** Frame gap past this => pose not drawn meanwhile: start at target. */
    static final float STALE_S = 0.25F;
    static final float MAX_STEP_S = 1 / 120F;

    private static final Vector3f HAND = new Vector3f();
    private static final Vector3f HAND_V = new Vector3f();
    private static final Vector3f OFF = new Vector3f();
    private static final Vector3f OFF_V = new Vector3f();
    private static final float[] PITCH = new float[2];
    private static final Vector3f ACCEL = new Vector3f();
    private static long lastNanos;

    private GrenadePose() {
    }

    public static final class Frame {
        public final Vector3f hand = new Vector3f();
        public final Vector3f offHand = new Vector3f();
        public float pitch;
        public boolean visible;
        public boolean pinOut;
        public float spoon;
        /** Off hand -> pin blend weight (pull / re-pin in progress), 0..1. */
        public float onPin;
    }

    public static void frame(float pt, Frame out) {
        float raise = LocalGrenade.lerp(pt, LocalGrenade.raiseO, LocalGrenade.raise);
        float pin = LocalGrenade.lerp(pt, LocalGrenade.pinO, LocalGrenade.pin);
        float cock = LocalGrenade.lerp(pt, LocalGrenade.cockO, LocalGrenade.cock);
        float spoon = LocalGrenade.lerp(pt, LocalGrenade.spoonO, LocalGrenade.spoon);
        float toss = LocalGrenade.toss < 0 ? -1 : LocalGrenade.lerp(pt, Math.max(0, LocalGrenade.tossO),
                LocalGrenade.toss);
        Vector3f hold = new Vector3f(LOWERED).lerp(HOLD, smooth(raise));
        out.hand.set(hold).lerp(COCKED, smooth(cock));
        out.pitch = PITCH_COCKED * smooth(cock);
        out.visible = true;
        if (toss >= 0) {
            Vector3f from = new Vector3f(HOLD).lerp(COCKED, LocalGrenade.tossFrom);
            float fromPitch = PITCH_COCKED * LocalGrenade.tossFrom;
            if (toss < RELEASE_AT) {
                float t = smooth(toss / RELEASE_AT);
                out.hand.set(from).lerp(RELEASE, t);
                out.pitch = Mth.lerp(t, fromPitch, PITCH_RELEASE);
            } else {
                out.hand.set(RELEASE).lerp(LOWERED, smooth((toss - RELEASE_AT) / (1 - RELEASE_AT)));
                out.pitch = PITCH_RELEASE;
                out.visible = false;
            }
        }
        out.pinOut = pin >= 0.5F;
        out.spoon = 1 - (1 - spoon) * (1 - spoon);
        // Off hand: up to the pin over the first half of the pull, away with it over the second.
        float reach = pin < 0.5F ? smooth(pin * 2) : smooth((1 - pin) * 2);
        out.onPin = reach;
        out.offHand.set(OFF_PARKED).lerp(OFF_PULLED, reach);
        follow(out, toss >= 0 && toss < RELEASE_AT ? OMEGA_THROW : OMEGA);
    }

    /** {@code out} targets -> sprung state, written back into {@code out}. */
    private static void follow(Frame out, float omega) {
        long now = Util.getNanos();
        float dt = (now - lastNanos) * 1e-9F;
        lastNanos = now;
        if (dt > STALE_S || dt < 0) {
            HAND.set(out.hand);
            OFF.set(out.offHand);
            PITCH[0] = out.pitch;
            HAND_V.zero();
            OFF_V.zero();
            PITCH[1] = 0;
            return;
        }
        for (int n = Math.max(1, (int) Math.ceil(dt / MAX_STEP_S)), i = 0; i < n; i++) {
            float h = dt / n;
            spring(HAND, HAND_V, out.hand, omega, h);
            spring(OFF, OFF_V, out.offHand, omega, h);
            PITCH[1] += (omega * omega * (out.pitch - PITCH[0]) - 2 * omega * PITCH[1]) * h;
            PITCH[0] += PITCH[1] * h;
        }
        out.hand.set(HAND);
        out.offHand.set(OFF);
        out.pitch = PITCH[0];
    }

    /** Critically damped, semi-implicit Euler. */
    private static void spring(Vector3f x, Vector3f v, Vector3f target, float omega, float h) {
        target.sub(x, ACCEL).mul(omega * omega).fma(-2 * omega, v);
        v.fma(h, ACCEL);
        x.fma(h, v);
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
