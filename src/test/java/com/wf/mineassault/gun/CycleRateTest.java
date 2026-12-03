package com.wf.mineassault.gun;

import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CycleRateTest {
    private static final GunDef LMG = GunLogicTest.gun("matestg:lmg");

    private static GunState full(GunDef def, int rounds) {
        return GunLogicTest.withMag(def, mag(1, BALL, rounds));
    }

    @Test
    void noCycleIsTheBaseRpm() {
        GunState s = full(LMG, 50);
        assertEquals(LMG.rpm(), CycleRate.nominal(LMG, s), 1e-3F);
        assertEquals(LMG.rpm(), CycleRate.rpm(LMG, s, 99), 1e-3F);
    }

    @Test
    void modeRpmOverridesTheBase() {
        GunState s = full(LMG, 50);
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(s.mode(), 900F), 0, 0, 0));
        assertEquals(900, CycleRate.nominal(d, s), 1e-3F);
        GunDef other = LMG.withCycle(new GunDef.Cycle(Map.of(), 0, 0, 0));
        assertEquals(LMG.rpm(), CycleRate.nominal(other, s), 1e-3F);
    }

    /** AN-94: AUTO string's first two at the lead rate, a pause past STRING_GAP intervals restarts the string. */
    @Test
    void autoLeadShotsThenTheBaseRate() {
        GunState s = full(LMG, 50).withMode(GunDef.FireMode.AUTO);
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(), 0, 0, 0, 1800, 2));
        double slow = FireMath.interval(d.rpm()), fast = FireMath.interval(1800);
        int k = CycleRate.string(d, s, Double.NaN, 0, 7);
        assertEquals(0, k);
        assertEquals(fast, CycleRate.interval(d, s, 1, k), 1e-9);
        k = CycleRate.string(d, s, 0, fast, k);
        assertEquals(slow, CycleRate.interval(d, s, 1, k), 1e-9, "second shot ends the lead");
        assertEquals(slow, CycleRate.interval(d, s, 1, CycleRate.string(d, s, fast, fast + slow, k)), 1e-9);
        assertEquals(0, CycleRate.string(d, s, fast, fast + CycleRate.STRING_GAP * slow + 0.01, k), "pause restarts");
        assertEquals(fast, CycleRate.fastest(d, s), 1e-9);
        assertEquals(slow, CycleRate.interval(d, s.withMode(GunDef.FireMode.SEMI), 1, 0), 1e-9, "auto only");
    }

    @Test
    void beltLoadSlowsFullerBelts() {
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(), 0, 0.1F, 0));
        float full = CycleRate.nominal(d, full(d, 100));
        float low = CycleRate.nominal(d, full(d, 10));
        assertTrue(full < low && low < d.rpm(), full + " < " + low + " < " + d.rpm());
        assertEquals(d.rpm() * (1 - 0.1F * GunLogic.roundsLeft(d, full(d, 100)) / 100F), full, 1e-2F);
    }

    @Test
    void heatScalesFromAmbientToMax() {
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(), -0.2F, 0, 0));
        GunState cold = full(d, 50);
        GunState hot = cold.withBarrel(new BarrelState(d.barrel().max(), 0, 0));
        assertEquals(d.rpm(), CycleRate.nominal(d, cold.withBarrel(BarrelState.NEW)), 1e-3F);
        assertEquals(d.rpm() * 0.8F, CycleRate.nominal(d, hot), 1e-2F);
    }

    @Test
    void jitterIsBoundedDeterministicAndCentred() {
        float j = 0.05F;
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(), 0, 0, j));
        GunState s = full(d, 50);
        double sum = 0;
        for (long seed = 0; seed < 4000; seed++) {
            float rpm = CycleRate.rpm(d, s, seed);
            assertEquals(rpm, CycleRate.rpm(d, s, seed), 0, "same seed, same rate");
            assertTrue(rpm >= d.rpm() * (1 - j) - 1e-3F && rpm <= d.rpm() * (1 + j) + 1e-3F, "rpm " + rpm);
            assertTrue(CycleRate.interval(d, s, seed) >= CycleRate.fastest(d, s) - 1e-9, "fastest bounds the interval");
            sum += rpm;
        }
        assertEquals(d.rpm(), sum / 4000, d.rpm() * 0.005, "uniform draw centred on the base");
    }

    @Test
    void intervalIsTheRpmGap() {
        GunState s = full(LMG, 50);
        assertEquals(FireMath.interval(LMG.rpm()), CycleRate.interval(LMG, s, 1), 1e-9);
    }

    @Test
    void factorIsBounded() {
        GunDef d = LMG.withCycle(new GunDef.Cycle(Map.of(), 0, 50F, 0));
        assertEquals(d.rpm() * GunDef.Cycle.MIN_FACTOR, CycleRate.nominal(d, full(d, 100)), 1e-2F);
    }
}
