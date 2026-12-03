package com.wf.mineassault.aim;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import com.wf.mineassault.pack.BreathHoldTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreathHoldTest {
    @Test
    void durationParsesTicksAndSecondsCaseInsensitively() {
        assertEquals(100, BreathHoldTime.parseTicks("100T", false));
        assertEquals(60, BreathHoldTime.parseTicks("3s", false));
        assertEquals(1, BreathHoldTime.parseTicks("0.01S", false));
        assertTrue(BreathHoldTime.valid("0t", true));
        assertFalse(BreathHoldTime.valid("3", false));
        assertFalse(BreathHoldTime.valid("-1S", false));
    }

    @Test
    void earlyReleaseUsesElapsedTicksAsCooldown() {
        BreathHold state = new BreathHold();
        assertTrue(state.press(100, 40, true));
        assertTrue(state.active());
        state.release(112, 80);
        assertFalse(state.active());
        assertEquals(20, state.remainingCooldown(104));
        assertEquals(12, state.remainingCooldown(112));
        assertFalse(state.press(123, 40, true));
        assertTrue(state.press(124, 40, true));
    }

    /** Tap (press + release, same tick) => grace expires before the next press. */
    @Test
    void tapCoolsDownPastTheSwayGrace() {
        BreathHold state = new BreathHold();
        assertTrue(state.press(100, 40, true));
        state.release(100, 80);
        assertEquals(BreathHold.GRACE_TICKS + 1, state.remainingCooldown(100));
        assertFalse(state.press(100 + BreathHold.GRACE_TICKS, 40, true));
        assertTrue(state.press(100 + BreathHold.GRACE_TICKS + 1, 40, true));
        assertTrue(state.update(101, false, 80));
        assertEquals(BreathHold.GRACE_TICKS + 1, state.remainingCooldown(101), "lost eligibility: same floor");
    }

    @Test
    void reachingLimitUsesConfiguredCooldownAndRequiresRelease() {
        BreathHold state = new BreathHold();
        assertTrue(state.press(100, 40, true));
        assertFalse(state.update(139, true, 80));
        assertTrue(state.update(140, true, 80));
        assertFalse(state.active());
        assertTrue(state.releaseRequired());
        assertEquals(80, state.remainingCooldown(140));
        assertFalse(state.press(220, 40, true));
        state.release(220, 80);
        assertFalse(state.releaseRequired());
        assertTrue(state.press(220, 40, true));
    }

    @Test
    void staminaLossEndsTheHoldAndStillRequiresAKeyRelease() {
        BreathHold state = new BreathHold();
        assertTrue(state.press(30, 40, true));
        assertTrue(state.update(35, false, 80));
        assertTrue(state.releaseRequired());
        assertEquals(5, state.remainingCooldown(35));
    }

    @Test
    void networkPayloadsCarryKeyEdgesAndServerTimers() {
        var commandBuffer = Unpooled.buffer();
        BreathHoldCommand.CODEC.encode(commandBuffer, new BreathHoldCommand(true));
        assertTrue(BreathHoldCommand.CODEC.decode(commandBuffer).pressed());

        BreathHoldState expected = new BreathHoldState(true, false, 17, 0);
        var stateBuffer = Unpooled.buffer();
        BreathHoldState.CODEC.encode(stateBuffer, expected);
        assertEquals(expected, BreathHoldState.CODEC.decode(stateBuffer));
    }

    @Test
    void swayBlendEasesInAndOutWithoutJumps() {
        BreathHoldSway blend = new BreathHoldSway();
        blend.held(true, 10);
        assertEquals(1, blend.scale(10), 1e-6F);
        assertTrue(blend.scale(12) > 0 && blend.scale(12) < 1);
        assertEquals(0, blend.scale(14), 1e-6F);
        blend.held(false, 14);
        assertEquals(0, blend.scale(14), 1e-6F);
        assertTrue(blend.scale(16) > 0 && blend.scale(16) < 1);
        assertEquals(1, blend.scale(18), 1e-6F);
    }

    @Test
    void reversingTheBlendKeepsItsCurrentValueContinuous() {
        BreathHoldSway blend = new BreathHoldSway();
        blend.held(true, 0);
        float beforeReverse = blend.scale(2);
        blend.held(false, 2);
        assertEquals(beforeReverse, blend.scale(2), 1e-6F);
    }
}
