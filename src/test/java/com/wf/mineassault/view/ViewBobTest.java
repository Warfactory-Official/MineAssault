package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewBobTest {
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
        assertEquals(new Vector3f(), ViewBob.sway(1.3F, 0, 1, new Vector3f(1, 1, 1)));
        assertEquals(new Vector3f(), ViewBob.swing(1.3F, 0, 1, new Vector3f(1, 1, 1)));
        float a = ViewBob.ACTION_WEIGHT;
        for (float sprint : new float[]{0, 0.5F, 1}) {
            for (float walk = 0; walk < 4; walk += 0.01F) {
                assertEquals(ViewBob.sway(walk, 1, sprint, new Vector3f()).length() * a,
                        ViewBob.sway(walk, a, sprint, new Vector3f()).length(), 1e-6);
                assertEquals(ViewBob.swing(walk, 1, sprint, new Vector3f()).length() * a,
                        ViewBob.swing(walk, a, sprint, new Vector3f()).length(), 1e-5);
            }
        }
    }

    /** Gun drops onto every foot strike: lowest within the third of a step after it, highest past mid-stride. */
    @Test
    void dipsAfterFootStrike() {
        for (float sprint : new float[]{0, 1}) {
            for (int step = 0; step < 6; step++) {
                float low = 0, high = 0, lo = 1, hi = -1;
                for (float u = 0; u < 1; u += 0.01F) {
                    float y = ViewBob.sway(step + u, 1, sprint, new Vector3f()).y;
                    if (y < lo) { lo = y; low = u; }
                    if (y > hi) { hi = y; high = u; }
                }
                String at = "sprint " + sprint + " step " + step + ": low " + low + " high " + high;
                assertTrue(low > 0.05F && low < 0.45F, at);
                assertTrue(high > 0.5F, at);
                assertTrue(hi - lo > 0.01F, at);
            }
        }
    }

    /** Muzzle left, right on alternate steps. */
    @Test
    void yawAlternatesFeet() {
        for (float sprint : new float[]{0, 1}) {
            for (int stride = 0; stride < 6; stride += 2) {
                assertTrue(ViewBob.swing(stride + 0.6F, 1, sprint, new Vector3f()).x
                        > ViewBob.swing(stride + 1.6F, 1, sprint, new Vector3f()).x, "stride " + stride);
            }
        }
    }

    /** Sprint: larger swing than the walk, means left to the carry. */
    @Test
    void sprintRidesTheCarry() {
        Vector3f mean = new Vector3f();
        float walk = 0, run = 0;
        int n = 0;
        for (float w = 0; w < 200; w += 0.01F, n++) {
            mean.add(ViewBob.sway(w, 1, 1, new Vector3f()));
            walk = Math.max(walk, Math.abs(ViewBob.swing(w, 1, 0, new Vector3f()).x));
            run = Math.max(run, Math.abs(ViewBob.swing(w, 1, 1, new Vector3f()).x));
        }
        assertEquals(0, mean.div(n).length(), 1e-3);
        assertTrue(run > walk, run + " vs " + walk);
    }

    /** Uneven steps, no jump at a strike or the curve seam. */
    @Test
    void stepsVaryWithoutJumps() {
        float lo = 2, hi = 0;
        Vector3f last = ViewBob.sway(0, 1, 1, new Vector3f()), next = new Vector3f();
        for (float w = 0.005F; w < 40; w += 0.005F) {
            float gain = ViewBob.stepGain(w);
            lo = Math.min(lo, gain);
            hi = Math.max(hi, gain);
            assertTrue(ViewBob.sway(w, 1, 1, next).distance(last) < 1e-3F, "walk " + w);
            last.set(next);
        }
        assertTrue(lo >= 1 - ViewBob.STEP_VARIATION && hi <= 1 + ViewBob.STEP_VARIATION, lo + " .. " + hi);
        assertTrue(hi - lo > ViewBob.STEP_VARIATION, lo + " .. " + hi);
    }
}
