package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.BreathHoldState;
import com.wf.mineassault.aim.BreathHoldSway;
import com.wf.mineassault.pack.BreathHoldTime;

/**
 * Client breath-hold prediction; server state ({@link #onState}) overrides. Client thread.
 * Times: client ticks. {@code releaseRequired}: key must be released before next hold.
 */
final class BreathHoldClient {
    interface Link {
        void send(boolean hold);
    }

    private final Link link;
    private final boolean weight;
    private final BreathHoldSway sway = new BreathHoldSway();
    private boolean keyDown;
    private boolean requestSent;
    private boolean held;
    private boolean releaseRequired;
    private long limitTicks = BreathHoldTime.DEFAULT_LIMIT_TICKS;
    private long overrunCooldownTicks = BreathHoldTime.DEFAULT_OVERRUN_COOLDOWN_TICKS;
    private float minStamina = 0.30F;
    private long endsAt;
    private long cooldownUntil;

    BreathHoldClient(Link link, boolean weight) {
        this.link = link;
        this.weight = weight;
    }

    boolean held() {
        return held;
    }

    float scale(double time) {
        return sway.scale(time);
    }

    void rules(long limitTicks, long overrunCooldownTicks, float minStamina) {
        this.limitTicks = limitTicks;
        this.overrunCooldownTicks = overrunCooldownTicks;
        this.minStamina = minStamina;
    }

    void onState(BreathHoldState state, long clock) {
        boolean wasHeld = held;
        held = state.active();
        if (wasHeld != held) sway.held(held, clock);
        releaseRequired = state.releaseRequired();
        requestSent = state.active() || state.releaseRequired();
        endsAt = clock + state.holdRemainingTicks();
        cooldownUntil = clock + state.cooldownRemainingTicks();
    }

    /** @return true when this call started a hold. */
    boolean update(boolean down, boolean eligible, long clock, float staminaFraction) {
        boolean pressed = down && !keyDown;
        boolean released = !down && keyDown;
        keyDown = down;
        if (released) {
            link.send(false);
            requestSent = false;
            if (held) sway.held(false, clock);
            held = false;
            releaseRequired = false;
            return false;
        }
        boolean started = false;
        if (pressed && eligible && !held && !releaseRequired
                && clock >= cooldownUntil
                && (!weight || staminaFraction >= minStamina)) {
            held = true;
            sway.held(true, clock);
            endsAt = clock + limitTicks;
            link.send(true);
            requestSent = true;
            started = true;
        }
        if (held && (!eligible || weight && staminaFraction < minStamina || clock >= endsAt)) {
            sway.held(false, clock);
            held = false;
            releaseRequired = true;
            if (clock >= endsAt) cooldownUntil = clock + overrunCooldownTicks;
        }
        return started;
    }

    void release(boolean down, long clock) {
        if (requestSent || held || releaseRequired) link.send(false);
        if (held) sway.held(false, clock);
        requestSent = false;
        held = false;
        releaseRequired = false;
        keyDown = down;
    }

    void reset() {
        keyDown = false;
        requestSent = false;
        held = false;
        releaseRequired = false;
        endsAt = cooldownUntil = 0;
        sway.reset();
    }
}
