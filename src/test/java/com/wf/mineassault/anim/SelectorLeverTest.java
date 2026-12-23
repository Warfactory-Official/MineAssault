package com.wf.mineassault.anim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SelectorLeverTest {
    /** Lever still while the hand reaches, turns through the drag, at the next detent before the release. */
    @Test
    void leverTurnsOnlyThroughTheDrag() {
        assertEquals(0, GunPoser.leverStep(GunPoser.SWITCH_REACH), 1e-6F);
        assertEquals(0.5F, GunPoser.leverStep(GunPoser.SWITCH_REACH + GunPoser.SWITCH_DRAG / 2), 1e-6F);
        assertEquals(1, GunPoser.leverStep(GunPoser.SWITCH_REACH + GunPoser.SWITCH_DRAG), 1e-6F);
        assertEquals(1, GunPoser.leverStep(1), 1e-6F);
    }

    @Test
    void singleDetentLeverHolds() {
        assertEquals(30, GunPoser.detent(new float[]{30}, 0, 0), 1e-6F);
        assertEquals(45, GunPoser.detent(new float[]{0, 90}, 0.5F, 0.5F), 1e-6F);
        assertEquals(90, GunPoser.detent(new float[]{0, 90}, 1, 0), 1e-6F);
    }
}
