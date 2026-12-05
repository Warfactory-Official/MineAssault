package com.wf.mineassault.anim;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ArmGoalsTest {
    private static final Vector3f REST_MAIN = new Vector3f(1, 0, 0), REST_SUPPORT = new Vector3f(0, 1, 0);

    @Test
    void noPoserUsesRests() {
        ArmGoals g = new ArmGoals();
        g.solve(null, true, REST_MAIN, REST_SUPPORT, false);
        assertTrue(g.hasMain);
        assertEquals(REST_MAIN, g.main);
        assertTrue(g.hasSupport);
        assertFalse(g.supportActive);
        assertEquals(REST_SUPPORT, g.support);
    }

    @Test
    void activeRestDrivesSupport() {
        ArmGoals g = new ArmGoals();
        g.solve(null, false, REST_MAIN, REST_SUPPORT, true);
        assertTrue(g.supportActive);
    }

    @Test
    void nothingToSolve() {
        ArmGoals g = new ArmGoals();
        g.solve(null, true, null, null, false);
        assertFalse(g.hasMain);
        assertFalse(g.hasSupport);
        assertFalse(g.supportActive);
    }
}
