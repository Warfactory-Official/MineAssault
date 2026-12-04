package com.wf.mineassault.gun.client;

import org.junit.jupiter.api.Test;

import static com.wf.mineassault.gun.client.Holster.Step.ENDED;
import static com.wf.mineassault.gun.client.Holster.Step.HOLDING;
import static com.wf.mineassault.gun.client.Holster.Step.IDLE;
import static com.wf.mineassault.gun.client.Holster.Step.RETURNED;
import static com.wf.mineassault.gun.client.Holster.Step.TAKEDOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HolsterTest {
    @Test
    void hotbarLeavingTheHeldGunAsksForATakedown() {
        Holster<String> h = new Holster<>();
        assertEquals(IDLE, h.tick(false, true, true, 1));
        assertEquals(IDLE, h.tick(false, false, false, 1));
        assertEquals(TAKEDOWN, h.tick(false, true, false, 1));
        assertEquals(TAKEDOWN, h.tick(false, true, false, 2), "no clip begun => asked again");
    }

    @Test
    void clipHoldsUntilItsEndThenEnds() {
        Holster<String> h = new Holster<>();
        h.begin("gun", 2);
        assertEquals("gun", h.stack());
        assertEquals(HOLDING, h.tick(false, true, false, 1.99F));
        assertEquals("gun", h.stack());
        assertEquals(ENDED, h.tick(false, true, false, 2));
        assertNull(h.stack());
        assertEquals(TAKEDOWN, h.tick(false, true, false, 2.05F));
    }

    @Test
    void reselectingDuringTheClipReturns() {
        Holster<String> h = new Holster<>();
        h.begin("gun", 2);
        assertEquals(RETURNED, h.tick(false, true, true, 1));
        assertNull(h.stack());
        assertEquals(IDLE, h.tick(false, true, true, 1.1F));
    }

    @Test
    void interactStaysBlockedUntilBothKeysReleased() {
        Holster<String> h = new Holster<>();
        h.begin("gun", 2);
        assertEquals(HOLDING, h.tick(true, true, false, 1));
        assertTrue(h.blocksInteract(false, true, false));
        assertEquals(ENDED, h.tick(true, true, false, 2));
        assertTrue(h.blocksInteract(false, false, true), "keys still down after the clip");
        h.tick(false, false, false, 3);
        assertFalse(h.blocksInteract(false, false, true));
    }

    @Test
    void interactBlockedWithAGunOrWhenHotbarLeftIt() {
        Holster<String> h = new Holster<>();
        assertTrue(h.blocksInteract(true, false, false));
        assertTrue(h.blocksInteract(false, true, false));
        assertFalse(h.blocksInteract(false, true, true));
        assertFalse(h.blocksInteract(false, false, false));
    }

    @Test
    void clearDropsSnapshotAndInertness() {
        Holster<String> h = new Holster<>();
        h.begin("gun", 5);
        h.clear();
        assertNull(h.stack());
        assertFalse(h.blocksInteract(false, false, true));
    }
}
