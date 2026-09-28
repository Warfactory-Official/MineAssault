package com.wf.mineassault.client.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MW {@code bulletModel_n} visibility: per coupled half, fed order. */
class MagRigTest {
    @Test
    void uncoupledRoundsFromTheTop() {
        assertTrue(MagRig.drawn(3, 30, 1, 2));
        assertFalse(MagRig.drawn(3, 30, 1, 3));
    }

    @Test
    void coupledHalvesCountSeparately() {
        assertTrue(MagRig.drawn(60, 30, 2, 0));
        assertTrue(MagRig.drawn(60, 30, 2, 32));
        assertFalse(MagRig.drawn(31, 30, 2, 1), "first half down to 1 round");
        assertTrue(MagRig.drawn(31, 30, 2, 0));
        assertTrue(MagRig.drawn(31, 30, 2, 32), "second half full");
        assertFalse(MagRig.drawn(30, 30, 2, 0), "first half dry");
        assertFalse(MagRig.drawn(2, 30, 2, 32), "second half down to 2");
        assertTrue(MagRig.drawn(2, 30, 2, 31));
    }
}
