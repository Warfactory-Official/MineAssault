package com.wf.mineassault.wear;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WearMathTest {
    @Test
    void accumulatorCarriesTheFraction() {
        WearMath.Step s = WearMath.accumulate(0.9F, 0.35F);
        assertEquals(1, s.points());
        assertEquals(0.25F, s.acc(), 1e-6);
        assertEquals(0, WearMath.accumulate(0.2F, -3).points(), "negative amount ignored");
        float acc = 0;
        int points = 0;
        for (int i = 0; i < 5000; i++) {
            WearMath.Step st = WearMath.accumulate(acc, 0.024F);
            acc = st.acc();
            points += st.points();
        }
        assertEquals(120, points, 1, "5000 shots x 0.024");
    }

    @Test
    void pickIsSeededAndFollowsTheWeights() {
        float[] w = {1, 3, 2, 1, 2};
        int[] n = new int[w.length];
        for (int p = 0; p < 90_000; p++) {
            int i = WearMath.pick(42, p, w);
            assertEquals(i, WearMath.pick(42, p, w), "same serial + point => same part");
            n[i]++;
        }
        for (int i = 0; i < w.length; i++) {
            assertEquals(w[i] / 9 * 90_000, n[i], 900, "role " + i);
        }
        int differ = 0;
        for (int p = 0; p < 100; p++) {
            differ += WearMath.pick(1, p, w) != WearMath.pick(2, p, w) ? 1 : 0;
        }
        assertTrue(differ > 40, "serials decorrelate: " + differ);
        assertEquals(-1, WearMath.pick(1, 0, new float[]{0, 0}));
    }

    @Test
    void curveIsZeroAboveOkAndMaxAtZero() {
        Curve c = Curve.DEFAULT;
        assertEquals(0, c.at(0.6F));
        assertEquals(0, c.at(1));
        assertEquals(0.5F, c.at(0), 1e-6);
        assertEquals(0.5F * 0.25F, c.at(0.3F), 1e-6, "half way, k = 2");
        assertEquals(0.5F, c.at(-1), 1e-6, "clamped");
        assertEquals(0.75F, WearMath.any(0.5F, 0.5F), 1e-6);
        assertEquals(0, WearMath.any());
    }

    @Test
    void misfireDrawIndependentOfTheJamDraw() {
        int both = 0;
        for (long seed = 0; seed < 10_000; seed++) {
            both += WearMath.misfireUnit(seed) < 0.5 && WearMath.unit(seed) < 0.5 ? 1 : 0;
        }
        assertEquals(2500, both, 200);
    }

    @Test
    void lengthClassByReference() {
        assertEquals("short", GunClass.RIFLE_GAS.lengthClass(368));
        assertEquals("standard", GunClass.RIFLE_GAS.lengthClass(415));
        assertEquals("long", GunClass.RIFLE_GAS.lengthClass(620));
        assertEquals("standard", GunClass.RIFLE_GAS.lengthClass(0), "unset => reference");
    }
}
