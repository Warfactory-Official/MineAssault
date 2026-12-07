package com.wf.mineassault.gun.client;

import com.wf.mineassault.gun.MagIncoming;
import com.wf.mineassault.gun.MagRef;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Predicted magazine swap / unload until the server's stack shows it. Client thread; times: seconds.
 * swap: clip ended locally, server swap not synced => incoming shown seated until host mag leaves
 * {@code from} or {@code until} passes (RTT + slack after clip). unload: mag clear not synced => predict empty.
 * {@code incoming}: the running swap's magazine; any other reload step forgets it.
 */
final class MagSwapPrediction {
    private boolean unloadPending;
    @Nullable
    private MagRef from;
    private float until = -1;
    @Nullable
    private MagIncoming incoming;

    boolean unloadPending() {
        return unloadPending;
    }

    boolean swapPending() {
        return until >= 0;
    }

    /** Read while a reload clip plays or {@link #swapPending}. */
    @Nullable
    MagIncoming incoming() {
        return incoming;
    }

    /** An action that seats no magazine starts (load, quick flip, clip, belt link). */
    void seatsNone() {
        incoming = null;
    }

    void unload(boolean pending) {
        unloadPending = pending;
        incoming = null;
    }

    /** Underbarrel mag never shows at host socket => not pending. */
    void swap(@Nullable MagRef hostMag, boolean underArmed, float now, MagIncoming next) {
        incoming = next;
        unloadPending = false;
        until = underArmed ? -1 : now;
        from = hostMag;
    }

    /** Gun changed. */
    void cancelSwap() {
        until = -1;
        incoming = null;
    }

    void tick(@Nullable MagRef hostMag, boolean reloading, float now, int rttTicks) {
        if (until < 0) return;
        if (!Objects.equals(hostMag, from) || !reloading && now > until) {
            until = -1;
        } else if (reloading) {
            until = now + (rttTicks + ShotPrediction.ADOPT_SLACK_TICKS) / 20F;
        }
    }
}
