package com.wf.mineassault.stance;

import com.norwood.ahf.stance.Posture;

/**
 * Adjust + W / S rungs, upright -> prone; box height non-increasing down it. Cross-posture rung waits out
 * {@link StanceRules} cooldowns.
 */
public final class StanceLadder {
    /** Top -> bottom. */
    static final Posture[] POSTURES = {Posture.STAND, Posture.STAND, Posture.STAND, Posture.KNEEL, Posture.KNEEL,
            Posture.KNEEL, Posture.PRONE, Posture.PRONE};
    static final int[] LEVELS = {0, -1, -2, 1, 0, -1, 1, 0};
    public static final int TOP = 0;
    public static final int BOTTOM = POSTURES.length - 1;
    /** Queued rungs not reached for this many ticks (no room, rules) => dropped. */
    public static final int GIVE_UP_TICKS = 30;

    private StanceLadder() {
    }

    /** Rung of {@code posture} at {@code level}; DOWNED => -1. */
    public static int rung(Posture posture, int level) {
        for (int i = 0; i < POSTURES.length; i++) {
            if (POSTURES[i] == posture && LEVELS[i] == level) {
                return i;
            }
        }
        return -1;
    }

    public static Posture posture(int rung) {
        return POSTURES[rung];
    }

    public static int level(int rung) {
        return LEVELS[rung];
    }

    /** {@code from} moved {@code presses} rungs down (negative = up), clamped. */
    public static int target(int from, int presses) {
        return Math.clamp(from + presses, TOP, BOTTOM);
    }

    /** Next rung from {@code from} toward {@code target}. */
    public static int next(int from, int target) {
        return from + Integer.signum(target - from);
    }
}
