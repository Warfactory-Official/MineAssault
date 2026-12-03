package com.wf.mineassault.aim;

/** Server-owned breath-hold timer. Times are absolute game ticks. */
public final class BreathHold {
    /** Post-hold sway grace (server {@code aMin = 0}): client eases sway back in. */
    public static final long GRACE_TICKS = (long) Math.ceil(BreathHoldSway.EASE_TICKS);
    /** Early-end cooldown floor: grace expires before the next press (tap spam => no permanent grace). */
    static final long MIN_COOLDOWN = GRACE_TICKS + 1;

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

    /** Key-up edge. Early release => cooldown {@code max(held, MIN_COOLDOWN)}. */
    public void release(long now, long overrunCooldownTicks) {
        if (active) {
            if (now >= endsAt) {
                cooldownUntil = safeAdd(now, Math.max(0, overrunCooldownTicks));
            } else {
                cooldownUntil = safeAdd(now, Math.max(MIN_COOLDOWN, now - startedAt));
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
        long cooldown = exceeded ? Math.max(0, overrunCooldownTicks) : Math.max(MIN_COOLDOWN, elapsed);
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
