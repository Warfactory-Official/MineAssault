package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewBobTest {
    private static final float[] FORWARD = {1, 0, 0}, BACK = {0, 1, 0}, SIDE = {0, 0, 1};

    @Test
    void amplitudeGates() {
        assertEquals(0, ViewBob.amplitude(false, 1, 0, 1, 1));
        assertEquals(0, ViewBob.amplitude(true, 1, 1, 1, 1), "full ADS");
        assertEquals(0, ViewBob.amplitude(true, 0, 0, 1, 1));
        assertEquals(1, ViewBob.amplitude(true, 1, 0, 1, 1), 1e-6, "walking hip");
        assertEquals(0.5F, ViewBob.amplitude(true, 0.5F, 0, 1, 1), 1e-6);
        assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.amplitude(true, 1, 0, ViewBob.ACTION_WEIGHT, 1), 1e-6);
        assertEquals(0.3F, ViewBob.amplitude(true, 1, 0, 1, 0.3F), 1e-6, "stance");
    }

    /** Stop at 60 fps, vanilla {@code bob} x 0.6 / tick: monotonic, far gentler peak step than raw, settled by 1 s. */
    @Test
    void recoveryIsSmooth() {
        float walk = 1, peak = 0, rawPeak = 0, raw = 1;
        for (int frame = 1; frame <= 60; frame++) {
            float bob = 0.1F * (float) Math.pow(0.6, frame / 3F);
            float next = ViewBob.settle(walk, bob, 1 / 60F);
            assertTrue(next <= walk, "frame " + frame);
            peak = Math.max(peak, walk - next);
            rawPeak = Math.max(rawPeak, raw - bob * 10);
            raw = bob * 10;
            walk = next;
        }
        assertTrue(peak < 0.6F * rawPeak, peak + " vs raw " + rawPeak);
        assertTrue(walk < 0.05F, "after 1 s " + walk);
    }

    /** World bob: walking and ADS none, sprint vanilla, continuous in both weights. */
    @Test
    void worldScaleSprintOnly() {
        assertEquals(0, ViewBob.scale(0, 0), "walking hip");
        assertEquals(0, ViewBob.scale(0, 1), "walking ADS");
        assertEquals(0, ViewBob.scale(1, 1), "sprint weight + full ADS");
        assertEquals(1, ViewBob.scale(1, 0), "sprinting");
        assertEquals(0.25F, ViewBob.scale(0.5F, 0.5F), 1e-6);
    }

    /** Fire included: drawn swing must settle while rounds leave along the unswung bore. */
    @Test
    void actionClipsAttenuate() {
        for (GunAction a : new GunAction[]{GunAction.RELOAD_TACTICAL, GunAction.RELOAD_EMPTY, GunAction.DRAW,
                GunAction.INSPECT, GunAction.CYCLE, GunAction.LOAD_LOOP, GunAction.FIRE, GunAction.FIRE_LAST}) {
            assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.actionTarget(a), a::name);
        }
        assertEquals(1, ViewBob.actionTarget(null));
    }

    /** No step: one frame moves the weight < 15% of the gap; 5 tau reaches it. */
    @Test
    void attenuationIsSmooth() {
        float w = ViewBob.approach(1, ViewBob.ACTION_WEIGHT, 1 / 60F);
        assertTrue(w < 1 && 1 - w < 0.15F * (1 - ViewBob.ACTION_WEIGHT), () -> "one frame " + w);
        assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.approach(1, ViewBob.ACTION_WEIGHT, 5 * ViewBob.TAU_S), 0.01);
    }

    /** Offset + swing scale with amp (=> bob decay stops them without a snap); zero amp => none. */
    @Test
    void scalesWithAmplitude() {
        assertEquals(new Vector3f(), ViewBob.sway(1.3F, 0, 1, FORWARD, new Vector3f(1, 1, 1)));
        assertEquals(new Vector3f(), ViewBob.swing(1.3F, 0, 1, FORWARD, new Vector3f(1, 1, 1)));
        for (float walk = 0; walk < 4; walk += 0.01F) {
            for (float[] g : new float[][]{FORWARD, BACK, SIDE}) {
                float a = ViewBob.ACTION_WEIGHT;
                assertEquals(ViewBob.sway(walk, 1, 0, g, new Vector3f()).length() * a,
                        ViewBob.sway(walk, a, 0, g, new Vector3f()).length(), 1e-6);
                assertEquals(ViewBob.swing(walk, 1, 0, g, new Vector3f()).length() * a,
                        ViewBob.swing(walk, a, 0, g, new Vector3f()).length(), 1e-5);
            }
        }
    }

    /** Vanilla's bob: gun low at every foot strike. */
    @Test
    void lowestAtFootStrike() {
        float strike = ViewBob.sway(3, 1, 0, FORWARD, new Vector3f()).y;
        assertEquals(strike, ViewBob.sway(4, 1, 0, FORWARD, new Vector3f()).y, 1e-4);
        for (float walk = 0; walk < 2; walk += 0.01F) {
            assertTrue(ViewBob.sway(walk, 1, 0, FORWARD, new Vector3f()).y >= strike - 1e-3F, "walk " + walk);
        }
        assertTrue(ViewBob.sway(3.5F, 1, 0, FORWARD, new Vector3f()).y > strike + 0.015F, "mid-stride high");
    }

    /** Muzzle left, right on alternate steps; near centre at each strike (forward crosses at 1.1). */
    @Test
    void yawAlternatesFeet() {
        for (float[] g : new float[][]{FORWARD, BACK, SIDE}) {
            assertEquals(0, ViewBob.swing(0, 1, 0, g, new Vector3f()).x, 1e-5);
            assertEquals(0, ViewBob.swing(1, 1, 0, g, new Vector3f()).x, 0.5);
            assertTrue(ViewBob.swing(0.5F, 1, 0, g, new Vector3f()).x > 0);
            assertTrue(ViewBob.swing(1.5F, 1, 0, g, new Vector3f()).x < 0);
        }
    }

    /** Walking forward leans the gun left, tucked back; back / side nearly level, smaller swing. */
    @Test
    void forwardGaitDominates() {
        Vector3f forward = ViewBob.swing(0.5F, 1, 0, FORWARD, new Vector3f());
        assertEquals(2, forward.x, 0.1);
        assertTrue(forward.y < -2, "lean " + forward.y);
        assertEquals(0.04F, ViewBob.sway(0.5F, 1, 0, FORWARD, new Vector3f()).z, 1e-3);
        for (float[] g : new float[][]{BACK, SIDE}) {
            Vector3f s = ViewBob.swing(0.5F, 1, 0, g, new Vector3f());
            assertTrue(s.x < 1 && Math.abs(s.y) < 0.3F, s::toString);
        }
    }

    /** Sprint carry: means gone, oscillation larger. */
    @Test
    void sprintDropsMeansScalesOscillation() {
        float mean = 0, walkSpan = 0, sprintSpan = 0, lo = 1, hi = -1, slo = 1, shi = -1;
        int n = 0;
        for (float walk = 0; walk < 2; walk += 0.01F, n++) {
            float y = ViewBob.sway(walk, 1, 0, FORWARD, new Vector3f()).y;
            float sy = ViewBob.sway(walk, 1, 1, FORWARD, new Vector3f()).y;
            mean += sy;
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
            slo = Math.min(slo, sy);
            shi = Math.max(shi, sy);
        }
        walkSpan = hi - lo;
        sprintSpan = shi - slo;
        assertEquals(0, mean / n, 2e-3);
        assertEquals(1 + ViewBob.SPRINT_GAIN, sprintSpan / walkSpan, 0.02);
    }

    /** Facing yaw 0 = +z; diagonals keep forward / back. */
    @Test
    void gaitFollowsMotion() {
        assertEquals(ViewBob.FORWARD, settled(0, 1, 0));
        assertEquals(ViewBob.FORWARD, settled(1, 1, 0));
        assertEquals(ViewBob.BACK, settled(0, -1, 0));
        assertEquals(ViewBob.BACK, settled(-1, -1, 0));
        assertEquals(ViewBob.SIDE, settled(1, 0, 0));
        assertEquals(ViewBob.SIDE, settled(-1, 0, 0));
        assertEquals(ViewBob.FORWARD, settled(1, 0, -90), "yaw -90 faces +x");
        float[] held = {0, 0, 1};
        ViewBob.gait(0, 0, 0, 1, held);
        assertEquals(1, held[ViewBob.SIDE], "stopped: held");
    }

    /** Weights keep sum 1 while crossfading; no step. */
    @Test
    void gaitCrossfades() {
        float[] w = {1, 0, 0};
        ViewBob.gait(0, -1, 0, 1 / 60F, w);
        assertTrue(w[ViewBob.FORWARD] > 0.85F && w[ViewBob.BACK] < 0.15F, () -> "one frame " + w[ViewBob.BACK]);
        assertEquals(1, w[0] + w[1] + w[2], 1e-5);
    }

    private static int settled(float dx, float dz, float yaw) {
        float[] w = {1F / 3, 1F / 3, 1F / 3};
        ViewBob.gait(dx * 0.2F, dz * 0.2F, yaw, 2, w);
        int best = 0;
        for (int i = 1; i < w.length; i++) {
            best = w[i] > w[best] ? i : best;
        }
        return best;
    }
}
