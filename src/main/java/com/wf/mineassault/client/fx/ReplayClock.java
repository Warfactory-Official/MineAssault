package com.wf.mineassault.client.fx;

/**
 * Level game time seen from a Flashback replay, which can seek: time then jumps back. Everything timed against the
 * game clock ({@code WFLights} flashes age as {@code 1 - (now - start) / life}: negative age => a peak many times
 * over and never expiring; {@link GunFx}'s held events wait on a stamp the clock already passed) must be dropped,
 * not left to run. Live play never rewinds, so it never reports one.
 */
final class ReplayClock {
    private long last = Long.MIN_VALUE;

    /** True when {@code now} is before the last time seen, in a replay. Records {@code now}. */
    boolean rewound(long now, boolean replay) {
        boolean back = replay && now < last;
        last = now;
        return back;
    }

    void reset() {
        last = Long.MIN_VALUE;
    }
}
