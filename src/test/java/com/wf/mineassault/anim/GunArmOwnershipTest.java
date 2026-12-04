package com.wf.mineassault.anim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GunArmOwnershipTest {
    @Test
    void drivesWhenNothingBails() {
        assertTrue(GunArmOwnership.drives(false, false, 0.0F, true));
    }

    @Test
    void invisibleBails() {
        assertFalse(GunArmOwnership.drives(true, false, 0.0F, true));
    }

    @Test
    void weaponsBlockedBails() {
        assertFalse(GunArmOwnership.drives(false, true, 0.0F, true));
    }

    @Test
    void climbingBails() {
        assertFalse(GunArmOwnership.drives(false, false, 0.01F, true));
    }

    @Test
    void missingGripRightBails() {
        assertFalse(GunArmOwnership.drives(false, false, 0.0F, false));
    }
}
