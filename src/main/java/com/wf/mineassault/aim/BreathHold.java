package com.wf.mineassault.aim;

/** Server-owned breath-hold timer. Times are absolute game ticks. */
public final class BreathHold {
    private boolean active;
    private boolean releaseRequired;
    private long startedAt;
    private long endsAt;
    private long cooldownUntil;

    public boolean press(long now, long limitTicks, boolean eligible) {
        if (!eligible || active || releaseRequired || now < cooldownUntil || limitTicks <= 0) return false;
        active = true;
        startedAt = now;
        endsAt = safeAdd(now, limitTicks);
        return true;
    }

    /** Called on the actual key-up edge. An early release cools down for exactly the time held. */
    public void release(long now, long overrunCooldownTicks) {
        if (active) {
            if (now >= endsAt) {
                cooldownUntil = safeAdd(now, Math.max(0, overrunCooldownTicks));
            } else {
                cooldownUntil = safeAdd(now, Math.max(0, now - startedAt));
            }
            active = false;
        }
        releaseRequired = false;
    }

    /** Limit expiry or lost eligibility forcibly ends the hold until key-up. */
    public boolean update(long now, boolean eligible, long overrunCooldownTicks) {
        if (!active || eligible && now < endsAt) return false;
        boolean exceeded = now >= endsAt;
        long elapsed = Math.clamp(now - startedAt, 0, Math.max(0, endsAt - startedAt));
        long cooldown = exceeded ? Math.max(0, overrunCooldownTicks) : elapsed;
        cooldownUntil = safeAdd(now, cooldown);
        active = false;
        releaseRequired = true;
        return true;
    }

    public boolean active() {
        return active;
    }

    public boolean releaseRequired() {
        return releaseRequired;
    }

    public long remainingHold(long now) {
        return active ? Math.max(0, endsAt - now) : 0;
    }

    public long remainingCooldown(long now) {
        return Math.max(0, cooldownUntil - now);
    }

    private static long safeAdd(long a, long b) {
        return b > Long.MAX_VALUE - a ? Long.MAX_VALUE : a + b;
    }
}
