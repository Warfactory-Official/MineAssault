package com.wf.mineassault.aim;

/** Smooth breath-sway scale: 1 = normal breathing motion, 0 = breath held. Times are client/server ticks. */
public final class BreathHoldSway {
    public static final float EASE_TICKS = 4.0F;
    private float from = 1;
    private float to = 1;
    private double startTick;

    /** Begins a reversible ease without a value jump if the hold changes during a transition. */
    public void held(boolean held, double nowTick) {
        float target = held ? 0 : 1;
        if (target == to) return;
        from = scale(nowTick);
        to = target;
        startTick = nowTick;
    }

    public float scale(double nowTick) {
        if (from == to) return to;
        float t = Math.clamp((float) ((nowTick - startTick) / EASE_TICKS), 0, 1);
        float eased = t * t * (3 - 2 * t);
        return from + (to - from) * eased;
    }

    public void reset() {
        from = to = 1;
        startTick = 0;
    }
}
