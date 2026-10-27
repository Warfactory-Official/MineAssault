package com.wf.mineassault.aim;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalkSwayTest {
    static final long SEED = 0x1234_5678_9ABCL;
    /** walkDist per tick at vanilla walk. */
    static final float STEP = WalkSway.WALK * 0.6F;

    /** Walks {@code ticks} at full ADS, then stands; max |offset| sampled at quarter ticks, final offset in {@code end}. */
    static float walk(WalkSway w, int ticks, float gain, float[] end) {
        float m = 0;
        float[] o = new float[2];
        for (int t = 0; t < ticks + WalkSway.SETTLE_TICKS; t++) {
            if (t < ticks) w.tick(t * STEP, (t + 1) * STEP, t, WalkSway.WALK, 0.03F, gain, SEED);
            for (int q = 0; q < 4; q++) {
                o[0] = o[1] = 0;
                w.add(t + q / 4.0, o);
                m = Math.max(m, (float) Math.hypot(o[0], o[1]));
            }
        }
        end[0] = end[1] = 0;
        w.add(ticks + WalkSway.SETTLE_TICKS, end);
        return m;
    }

    @Test
    void walkingKicksBoundedAndSettles() {
        float[] end = new float[2];
        float m = walk(new WalkSway(), 200, 1, end);
        assertTrue(m > 0.1F && m <= WalkSway.BOUND, "max " + m);
        assertTrue(Math.hypot(end[0], end[1]) < 0.01F * WalkSway.BOUND, "settled " + end[0] + "," + end[1]);
    }

    @Test
    void hipAndCreepDoNotKick() {
        float[] end = new float[2];
        assertEquals(0, walk(new WalkSway(), 200, 0, end));
        WalkSway w = new WalkSway();
        w.tick(0.9F, 1.1F, 0, 0.02F, 0.03F, 1, SEED);
        w.add(WalkSway.RISE_TICKS, end);
        assertEquals(0, end[0]);
    }

    @Test
    void stepsAlternateYawAndDipPitch() {
        WalkSway w = new WalkSway();
        float[] a = new float[2];
        float[] b = new float[2];
        w.tick(0.5F, 1.5F, 0, WalkSway.WALK, 0.03F, 1, SEED);
        w.add(0.5 + WalkSway.RISE_TICKS, a);
        w.tick(1.5F, 2.5F, 30, WalkSway.WALK, 0.03F, 1, SEED);
        w.add(30.5 + WalkSway.RISE_TICKS, b);
        assertTrue(a[0] * b[0] < 0, a[0] + " " + b[0]);
        assertTrue(a[1] > 0 && b[1] > 0);
        assertTrue(Math.abs(a[0]) <= WalkSway.YAW_DEG && a[1] <= WalkSway.PITCH_DEG);
    }

    @Test
    void gunShiftsOffTheEyeAndSettlesLater() {
        WalkSway w = new WalkSway();
        Vector3f a = new Vector3f(), b = new Vector3f();
        float[] aim = new float[2];
        w.tick(0.5F, 1.5F, 0, WalkSway.WALK, 0.03F, 1, SEED);
        w.shift(0.5 + WalkSway.SHIFT_RISE_TICKS, a);
        assertTrue(a.x > 0 && a.x <= WalkSway.SHIFT_X && a.y < 0 && a.y >= -WalkSway.SHIFT_Y && a.z == 0, a.toString());
        w.add(0.5 + 3 * WalkSway.SHIFT_RISE_TICKS, aim);
        w.shift(0.5 + 3 * WalkSway.SHIFT_RISE_TICKS, b);
        assertTrue(b.x / a.x > Math.abs(aim[0]) / WalkSway.YAW_DEG, "picture recovers after the aim");
        w.tick(1.5F, 2.5F, 40, WalkSway.WALK, 0.03F, 1, SEED);
        w.shift(40.5 + WalkSway.SHIFT_RISE_TICKS, b);
        assertTrue(b.x < 0, "other foot " + b);
    }

    @Test
    void landingDwarfsAFootfallAndSettlesInsideTheServerBound() {
        WalkSway w = new WalkSway();
        w.impact(0, 1, false, SEED);
        float[] a = new float[2];
        w.add(WalkSway.RISE_TICKS, a);
        assertTrue(a[1] > 2 * WalkSway.BOUND && a[1] <= WalkSway.LAND_PITCH_DEG, "pitch " + a[1]);
        assertTrue(Math.hypot(a[0], a[1]) <= WalkSway.IMPACT_BOUND);
        float[] end = new float[2];
        w.add(WalkSway.SETTLE_TICKS, end);
        assertTrue(Math.hypot(end[0], end[1]) < 0.01F * WalkSway.IMPACT_BOUND, end[0] + "," + end[1]);
        Vector3f v = new Vector3f();
        w.shift(WalkSway.SHIFT_RISE_TICKS, v);
        assertTrue(v.y < -WalkSway.SHIFT_Y, v.toString());
    }

    @Test
    void takeoffKicksUpAndAirDecaysAfterLanding() {
        WalkSway w = new WalkSway();
        w.impact(0, 1, true, SEED);
        float[] a = new float[2];
        w.add(WalkSway.RISE_TICKS, a);
        assertTrue(a[1] < 0, "pitch " + a[1]);
        assertEquals(1, WalkSway.air(false, 99));
        assertEquals(1, WalkSway.air(true, 0));
        assertEquals(0, WalkSway.air(true, WalkSway.LAND_TICKS));
    }
}
