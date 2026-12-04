package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.BreathHoldState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreathHoldClientTest {
    private final List<Boolean> sent = new ArrayList<>();

    private BreathHoldClient client(boolean weight) {
        BreathHoldClient c = new BreathHoldClient(sent::add, weight);
        c.rules(100, 40, 0.3F);
        return c;
    }

    @Test
    void pressWhenEligibleStartsHoldAndSends() {
        BreathHoldClient c = client(false);
        assertTrue(c.update(true, true, 10, 1));
        assertTrue(c.held());
        assertEquals(List.of(true), sent);
    }

    @Test
    void pressWhenIneligibleDoesNothing() {
        BreathHoldClient c = client(false);
        assertFalse(c.update(true, false, 10, 1));
        assertFalse(c.held());
        assertTrue(sent.isEmpty());
    }

    @Test
    void keyReleaseSendsReleaseAndClears() {
        BreathHoldClient c = client(false);
        c.update(true, true, 10, 1);
        assertFalse(c.update(false, true, 12, 1));
        assertFalse(c.held());
        assertEquals(List.of(true, false), sent);
    }

    @Test
    void overrunRequiresReleaseAndCooldown() {
        BreathHoldClient c = client(false);
        c.update(true, true, 0, 1);
        c.update(true, true, 100, 1);
        assertFalse(c.held());
        c.update(true, true, 101, 1);
        assertFalse(c.held());
        c.update(false, true, 102, 1);
        c.update(true, true, 120, 1);
        assertFalse(c.held());
        c.update(false, true, 121, 1);
        c.update(true, true, 140, 1);
        assertTrue(c.held());
    }

    @Test
    void ineligibleEndsHoldWithoutCooldown() {
        BreathHoldClient c = client(false);
        c.update(true, true, 0, 1);
        c.update(true, false, 5, 1);
        assertFalse(c.held());
        c.update(false, true, 6, 1);
        c.update(true, true, 7, 1);
        assertTrue(c.held());
    }

    @Test
    void lowStaminaGatedOnlyWithWeight() {
        BreathHoldClient with = client(true);
        assertFalse(with.update(true, true, 0, 0.1F));
        BreathHoldClient without = client(false);
        assertTrue(without.update(true, true, 0, 0.1F));
        sent.clear();
        with.update(false, true, 1, 1);
        with.update(true, true, 2, 0.5F);
        assertTrue(with.held());
        with.update(true, true, 3, 0.1F);
        assertFalse(with.held());
    }

    @Test
    void serverStateOverridesAndTimersRebase() {
        BreathHoldClient c = client(false);
        c.onState(new BreathHoldState(true, false, 50, 0), 10);
        assertTrue(c.held());
        c.update(true, true, 59, 1);
        assertTrue(c.held());
        c.update(true, true, 60, 1);
        assertFalse(c.held());
        c.onState(new BreathHoldState(false, true, 0, 30), 100);
        assertFalse(c.held());
        c.release(false, 101);
        assertEquals(List.of(false), sent);
    }

    @Test
    void releaseSilentWhenNothingRequested() {
        BreathHoldClient c = client(false);
        c.release(false, 0);
        assertTrue(sent.isEmpty());
    }

    @Test
    void swayScaleEasesToZeroWhileHeld() {
        BreathHoldClient c = client(false);
        c.update(true, true, 10, 1);
        assertEquals(1F, c.scale(10), 1e-6);
        assertEquals(0F, c.scale(10 + 4), 1e-6);
        c.reset();
        assertEquals(1F, c.scale(100), 1e-6);
    }
}
