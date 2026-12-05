package com.wf.mineassault.aim;

/** Smoothstep on [0, 1]. */
public final class Ease {
    private Ease() {
    }

    public static float smooth(float x) {
        return x * x * (3 - 2 * x);
    }
}
