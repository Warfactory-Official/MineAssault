package com.wf.mineassault.client.view;

/** Applies arm-crop correction immediately when needed and eases its release to avoid weapon depth snaps. */
final class ArmCropSmoother {
    static final float RELEASE_SECONDS = 0.055F;
    private static final float MAX_STEP_SECONDS = 0.1F;
    private static final float SETTLE_METRES = 1e-5F;

    private boolean initialized;
    private long lastNanos;
    private float value;

    float update(float target, long nowNanos) {
        target = Math.clamp(target, 0, ArmCropCorrection.MAX_METRES);
        if (!initialized) {
            initialized = true;
            lastNanos = nowNanos;
            return value = target;
        }
        float dt = Math.clamp((nowNanos - lastNanos) / 1_000_000_000F, 0, MAX_STEP_SECONDS);
        lastNanos = nowNanos;
        if (target >= value) {
            value = target;
        } else {
            float release = 1 - (float) Math.exp(-dt / RELEASE_SECONDS);
            value += (target - value) * release;
            if (Math.abs(target - value) < SETTLE_METRES) value = target;
        }
        return value;
    }

    void reset() {
        initialized = false;
        lastNanos = 0;
        value = 0;
    }
}
