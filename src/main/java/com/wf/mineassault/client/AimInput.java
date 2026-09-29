package com.wf.mineassault.client;

/**
 * Right mouse, Arma: press {@code < HOLD_TICKS} => ADS toggled on release; longer => {@link #hold} (temporary zoom)
 * while down, ADS unchanged. Time in client ticks, injected.
 */
public final class AimInput {
    /** 0.2 s. */
    static final int HOLD_TICKS = 4;
    /**
     * World FOV divisor at full hold, on top of the sight zoom. 70 deg -> 50 deg: close look without losing the
     * periphery; PiP ring grows by the same factor (magnification in the picture unchanged).
     */
    static final float HOLD_ZOOM = 1.4F;
    /** Hold ease progress per tick: 0.15 s in or out. */
    static final float HOLD_STEP = 1 / 3F;

    boolean ads;
    boolean hold;
    private boolean down;
    private int pressAt;

    void tick(boolean down, int now) {
        if (down && !this.down) {
            pressAt = now;
        } else if (!down && this.down && !hold) {
            ads = !ads;
        }
        hold = down && now - pressAt >= HOLD_TICKS;
        this.down = down;
    }

    /** Press dropped without a toggle (screen opened); ADS kept. */
    void cancel() {
        down = hold = false;
    }

    void off() {
        cancel();
        ads = false;
    }

    /** {@code adsProgress}: linear ADS; sprint waits until it is back at hip. */
    boolean sprintAllowed(float adsProgress) {
        return !ads && adsProgress <= 0;
    }

    /** World FOV divisor of eased hold progress {@code e}. */
    static float zoom(float e) {
        return 1 + (HOLD_ZOOM - 1) * e;
    }
}
