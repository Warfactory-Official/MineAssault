package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JiggleTest {
    private static final float DT = 1 / 60F, ARM = 0.1F;

    private static Jiggle.State state(GunDef.Jiggle params) {
        Jiggle j = new Jiggle(new int[]{0}, new int[][]{{0}}, new Vector3f[]{new Vector3f(0, ARM, 0)},
                new GunDef.Jiggle[]{params}, new int[]{-1}, new Quaternionf[]{new Quaternionf()});
        Jiggle.State st = new Jiggle.State();
        st.reset(j, Vec3.ZERO);
        st.place(0, new Vector3f(), new Vector3f(0, ARM, 0));
        return st;
    }

    /** Deflection of the tip off its (followed) rest about the pivot, deg. */
    private static float angle(Jiggle.State st) {
        Vector3f r = new Vector3f(st.x[0]).sub(st.p0[0]);
        return (float) Math.toDegrees(r.angle(new Vector3f(st.t0[0]).sub(st.p0[0])));
    }

    /** Pivot path {@code x(t)} along X; max deflection over [from, to] s, rest length checked every frame. */
    private static float run(Jiggle.State st, java.util.function.DoubleUnaryOperator x, float from, float to,
                             @Nullable Vector3fc axis) {
        float max = 0;
        for (int i = 1; i * DT <= to; i++) {
            Vector3f p = new Vector3f((float) x.applyAsDouble(i * DT), 0, 0);
            st.step(0, p, new Vector3f(p).add(0, ARM, 0), axis, DT);
            assertEquals(ARM, st.x[0].distance(st.p0[0]), 1e-5F);
            if (axis != null) assertEquals(0, new Vector3f(st.x[0]).sub(st.p0[0]).dot(axis), 1e-5F);
            if (i * DT >= from) max = Math.max(max, angle(st));
        }
        return max;
    }

    @Test
    void steadyMotionLeavesNoLag() {
        Jiggle.State st = state(new GunDef.Jiggle(6, 0.15F, 10, null, 0, false, 0, false));
        // start from rest = velocity step; steady state after
        float lag = run(st, t -> 5 * t, 2.5F, 3, null);
        assertTrue(lag < 0.01F, "lag " + lag);
    }

    @Test
    void stopSwingsWithinTheLimitThenSettles() {
        Jiggle.State st = state(new GunDef.Jiggle(6, 0.15F, 10, null, 0, false, 0, false));
        // 3 m/s for 0.5 s, then held
        java.util.function.DoubleUnaryOperator path = t -> 3 * Math.min(t, 0.5);
        float swing = run(st, path, 0.5F, 0.8F, null);
        assertTrue(swing > 1 && swing <= 10 + 1e-3F, "swing " + swing);
        assertTrue(run(st, path, 3.5F, 4, null) < 0.05F);
    }

    /**
     * Soft constraint: acceleration ramped 0 -> 16 m/s^2 over 1 s, then held; a plain spring would rest at 14.4 deg
     * (past the 12 deg stop) => settles inside the soft band, never on the hard stop.
     */
    @Test
    void softConstraintHoldsOffTheHardStop() {
        GunDef.Jiggle params = new GunDef.Jiggle(4, 0.4F, 12, null, 0, false, 0, false);
        // x(t): jerk 16 m/s^3 to t = 1, then constant 16 m/s^2
        java.util.function.DoubleUnaryOperator path = t -> t < 1 ? 16 * t * t * t / 6
                : 16 / 6.0 + 8 * (t - 1) + 8 * (t - 1) * (t - 1);
        float max = run(state(params), path, 0, 3, null);
        float rest = run(state(params), path, 2.9F, 3, null);
        assertTrue(max < 11.5F, "max " + max);
        assertTrue(rest > 6 && rest < 11, "rests at " + rest);
    }

    /** Frames 8-26 ms, the pose drawn on their clock: an even walk never moves the part. */
    @Test
    void unevenFramesDoNotKickAWalkingGun() {
        Jiggle.State st = state(new GunDef.Jiggle(7, 0.12F, 5, null, 0, false, 0, false));
        java.util.Random random = new java.util.Random(1);
        float t = 0, worst = 0;
        while (t < 6) {
            float dt = 0.008F + 0.018F * random.nextFloat();
            t += dt;
            Vector3f p = new Vector3f(4.3F * t, 0, 0);
            st.step(0, p, new Vector3f(p).add(0, ARM, 0), null, dt);
            if (t > 3) worst = Math.max(worst, angle(st));
        }
        assertTrue(worst < 0.1F, "shakes " + worst + " deg");
    }

    /** Walk bob 2 Hz +-2 cm: tick-sampled + lerped (velocity steps each 50 ms) vs smooth => same swing, within 10%. */
    @Test
    void tickLerpedMotionDoesNotChatter() {
        GunDef.Jiggle params = new GunDef.Jiggle(2, 0.35F, 12, null, 0, false, 0, false);
        Jiggle.State smooth = state(params), ticked = state(params);
        java.util.function.DoubleUnaryOperator bob = t -> 0.02 * Math.sin(2 * Math.PI * 2 * t);
        java.util.function.DoubleUnaryOperator lerped = t -> {
            double tick = Math.floor(t / 0.05) * 0.05, f = (t - tick) / 0.05;
            return bob.applyAsDouble(tick) * (1 - f) + bob.applyAsDouble(tick + 0.05) * f;
        };
        float worst = 0, peak = 0;
        for (int i = 1; i * DT <= 4; i++) {
            float t = i * DT;
            Vector3f p = new Vector3f((float) bob.applyAsDouble(t), 0, 0), q = new Vector3f((float) lerped.applyAsDouble(t), 0, 0);
            smooth.step(0, p, new Vector3f(p).add(0, ARM, 0), null, DT);
            ticked.step(0, q, new Vector3f(q).add(0, ARM, 0), null, DT);
            if (t >= 2) {
                worst = Math.max(worst, Math.abs(angle(smooth) - angle(ticked)));
                peak = Math.max(peak, angle(smooth));
            }
        }
        assertTrue(worst < 0.1F * peak, "chatter " + worst + " of swing " + peak);
    }

    @Test
    void hingeIgnoresMotionAlongItsAxis() {
        Vector3f axis = new Vector3f(1, 0, 0);
        Jiggle.State st = state(new GunDef.Jiggle(6, 0.15F, 10, axis, 0, false, 0, false));
        assertTrue(run(st, t -> 3 * Math.min(t, 0.5), 0, 1, axis) < 1e-3F);
        Vector3f across = new Vector3f(0, 0, 1);
        st = state(new GunDef.Jiggle(6, 0.15F, 10, across, 0, false, 0, false));
        assertTrue(run(st, t -> 3 * Math.min(t, 0.5), 0.5F, 0.8F, across) > 1);
    }

    @Test
    void shutLidAndHeldPartStayOnThePose() {
        assertEquals(0, Jiggle.share(true, 0, 1), "shut lid");
        assertEquals(1, Jiggle.share(true, 80, 1), "open lid");
        assertEquals(0, Jiggle.share(true, 80, Jiggle.HELD_M / 2), "lid in the hand");
        assertEquals(1, Jiggle.share(false, 0, 1), "handle");
        assertEquals(0, Jiggle.share(false, 0, 0), "handle in the hand");
        float w = 1;
        for (int i = 0; i < 10; i++) w = Jiggle.ramp(w, 0, DT);
        assertEquals(0, w);
        assertTrue(Jiggle.ramp(0, 1, DT) < 0.2F, "eases back in");
        assertEquals(0.5F, Jiggle.gap(new Vector3f(1, 0.5F, 0), new Vector3f(), new Vector3f(2, 0, 0)), 1e-6F);
    }
}
