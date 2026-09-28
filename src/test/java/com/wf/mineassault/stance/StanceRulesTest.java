package com.wf.mineassault.stance;

import com.norwood.ahf.stance.Posture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StanceRulesTest {
    /** Kneel = vanilla sneak factor once (never twice with the crouch key); prone on top of vanilla's crawl 0.3. */
    @Test
    void movementFactors() {
        assertEquals(1, StanceRules.inputFactor(Posture.STAND, false, 0.3F, false));
        assertEquals(0.3F, StanceRules.inputFactor(Posture.KNEEL, false, 0.3F, false), 1e-6);
        assertEquals(1, StanceRules.inputFactor(Posture.KNEEL, true, 0.3F, false), "crouch key already applied");
        assertEquals(StanceRules.PRONE_SPEED, StanceRules.inputFactor(Posture.PRONE, true, 0.3F, false), 1e-6);
        assertEquals(0, StanceRules.inputFactor(Posture.KNEEL, false, 0.3F, true), "slide: momentum only");
        assertTrue(StanceRules.sprintAllowed(Posture.STAND));
        assertFalse(StanceRules.sprintAllowed(Posture.KNEEL));
        assertFalse(StanceRules.sprintAllowed(Posture.PRONE));
    }
}
