package com.wf.mineassault.guided;

/**
 * Lock-on state machine, one per shooter. Held target valid => progress + 1 per tick up to {@code lockTicks};
 * invalid => progress frozen, reset after {@code graceTicks} invalid ticks; no target => best candidate acquired at
 * progress 1.
 */
public final class LockTrack {
    public static final int NONE = -1;

    private int target = NONE;
    private int progress;
    private int lost;

    /** {@code best}: candidate entity id, read only while no target is held (or its grace ends this tick). */
    public void tick(boolean heldValid, int best, int lockTicks, int graceTicks) {
        if (target != NONE) {
            if (heldValid) {
                lost = 0;
                progress = Math.min(progress + 1, lockTicks);
                return;
            }
            if (++lost <= graceTicks) {
                return;
            }
            reset();
        }
        if (best != NONE) {
            target = best;
            progress = 1;
        }
    }

    /** True => {@link #tick} reads {@code best} this tick. */
    public boolean searching(boolean heldValid, int graceTicks) {
        return target == NONE || !heldValid && lost + 1 > graceTicks;
    }

    public void reset() {
        target = NONE;
        progress = 0;
        lost = 0;
    }

    public int target() {
        return target;
    }

    public int progress() {
        return progress;
    }

    public boolean locked(int lockTicks) {
        return target != NONE && progress >= lockTicks;
    }
}
