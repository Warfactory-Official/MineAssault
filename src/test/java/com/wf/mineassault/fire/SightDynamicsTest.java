package com.wf.mineassault.fire;

import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.pack.def.Slot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SightDynamicsTest {
    private static final Sights.Sight OPTIC = Sights.Sight.plain(List.of(Slot.SIGHT), 0, 1, 0,
            true, 0, -60, List.of(100F), 0);

    @Test
    void flexLagsRecoilAndSettles() {
        float[] out = new float[2];
        SightDynamics.angles(OPTIC, 10, -5, 0, 0, out);
        assertEquals(-0.14F, out[0], 1e-6F);
        assertEquals(0.07F, out[1], 1e-6F);
        assertTrue(SightDynamics.matches(OPTIC, new float[]{10, -5}, new float[]{8, -4}, new float[]{0, 0},
                new float[]{0, 0}, out[0], out[1]));
        assertFalse(SightDynamics.matches(OPTIC, new float[]{10, -5}, new float[]{8, -4}, new float[]{0, 0},
                new float[]{0, 0}, 0.3F, 0));
        SightDynamics.angles(OPTIC, 0, 0, 0, 0, out);
        assertEquals(0, out[0], 0);
        assertEquals(0, out[1], 0);
        SightDynamics.angles(OPTIC, 100, -100, 0, 0, out);
        assertEquals(-SightDynamics.MAX_FLEX_DEG, out[0]);
        assertEquals(SightDynamics.MAX_FLEX_DEG, out[1]);
        Sights.Sight biased = Sights.Sight.plain(List.of(Slot.SIGHT), 0, 1, 0, true,
                0, -60, List.of(100F), 0).withMisalignment(0.1F, -0.05F);
        SightDynamics.angles(biased, 0, 0, 0, 0, out);
        assertEquals(0.1F, out[0]);
        assertEquals(-0.05F, out[1]);
        Sights.Sight iron = Sights.Sight.plain(null, 0, 1, 0, false, 0, -60, List.of(100F), 0);
        SightDynamics.angles(iron, 25, -25, 0, 0, out);
        assertEquals(0, out[0], 0);
        assertEquals(0, out[1], 0);
    }

    @Test
    void driftGrowsUnderSustainedFireAndClampsSeparately() {
        float[] out = new float[2];
        SightDynamics.angles(OPTIC, 0, 0, 10, -5, out);
        assertEquals(-0.14F, out[0], 1e-6F);
        assertEquals(0.07F, out[1], 1e-6F);
        SightDynamics.angles(OPTIC, 0, 0, 1000, -1000, out);
        assertEquals(-SightDynamics.MAX_DRIFT_DEG, out[0]);
        assertEquals(SightDynamics.MAX_DRIFT_DEG, out[1]);
        assertTrue(SightDynamics.MAX_DRIFT_DEG > SightDynamics.MAX_FLEX_DEG);
    }
}
