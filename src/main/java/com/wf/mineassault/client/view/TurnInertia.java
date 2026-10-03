package com.wf.mineassault.client.view;

import org.joml.Vector2f;

/** Smoothed camera-turn velocity mapped to capped, mass-scaled viewmodel angular lag. */
public final class TurnInertia {
    static final float MAX_LAG_DEG = 1.5F;
    static final float RESPONSE_S = 0.04F;
    static final float RELEASE_S = 0.055F;
    static final float FOLLOW_S = 0.035F;
    static final float REFERENCE_I_PITCH = 0.16F;
    static final float REFERENCE_I_YAW = 0.16F;
    private static final float MIN_SAMPLE_S = 1F / 1000F;
    private static final float MAX_SAMPLE_S = 0.1F;
    private static final float EVENT_FALLBACK_S = 1F / 60F;
    private static final float MIN_RATIO = 0.05F;
    private static final float MAX_RATIO = 16F;

    private long lastTurnNanos;
    private long lastUpdateNanos;
    private float yawVelocity;
    private float pitchVelocity;
    private float yawLag;
    private float pitchLag;

    /** Deltas are effective camera rotations in degrees after ADS zoom and deadzone routing. */
    public void recordTurn(float yawDeltaDeg, float pitchDeltaDeg, long nowNanos) {
        if (!Float.isFinite(yawDeltaDeg) || !Float.isFinite(pitchDeltaDeg)
                || yawDeltaDeg == 0 && pitchDeltaDeg == 0) return;
        float dt = lastTurnNanos == 0 ? EVENT_FALLBACK_S
                : (nowNanos - lastTurnNanos) / 1_000_000_000F;
        dt = Math.clamp(dt, MIN_SAMPLE_S, MAX_SAMPLE_S);
        if (lastTurnNanos == 0 || nowNanos - lastTurnNanos > RELEASE_S * 1_000_000_000L) {
            yawVelocity = 0;
            pitchVelocity = 0;
        }
        float blend = 1 - (float) Math.exp(-dt / 0.025F);
        yawVelocity += (yawDeltaDeg / dt - yawVelocity) * blend;
        pitchVelocity += (pitchDeltaDeg / dt - pitchVelocity) * blend;
        lastTurnNanos = nowNanos;
    }

    /** Writes {@code {yaw, pitch}} lag angles in degrees. Firing clears lag and velocity immediately. */
    public Vector2f sample(float pitchInertia, float yawInertia, boolean firing, long nowNanos, Vector2f out) {
        if (firing || !(pitchInertia > 0) || !(yawInertia > 0)) {
            reset(nowNanos);
            return out.zero();
        }
        float dt = lastUpdateNanos == 0 ? 1F / 60F
                : Math.clamp((nowNanos - lastUpdateNanos) / 1_000_000_000F, 0, 0.05F);
        lastUpdateNanos = nowNanos;
        float release = (float) Math.exp(-dt / RELEASE_S);
        yawVelocity *= release;
        pitchVelocity *= release;

        float pitchTarget = pitchVelocity * response(pitchInertia, REFERENCE_I_PITCH);
        float yawTarget = -yawVelocity * response(yawInertia, REFERENCE_I_YAW);
        float targetLength = (float) Math.hypot(yawTarget, pitchTarget);
        if (targetLength > MAX_LAG_DEG) {
            float scale = MAX_LAG_DEG / targetLength;
            yawTarget *= scale;
            pitchTarget *= scale;
        }
        float follow = 1 - (float) Math.exp(-dt / FOLLOW_S);
        yawLag += (yawTarget - yawLag) * follow;
        pitchLag += (pitchTarget - pitchLag) * follow;
        return out.set(yawLag, pitchLag);
    }

    public void reset() {
        reset(0);
    }

    private void reset(long nowNanos) {
        yawVelocity = pitchVelocity = yawLag = pitchLag = 0;
        lastTurnNanos = nowNanos;
        lastUpdateNanos = nowNanos;
    }

    private static float response(float inertia, float reference) {
        float ratio = Math.clamp(inertia / reference, MIN_RATIO, MAX_RATIO);
        return RESPONSE_S * (float) Math.sqrt(ratio);
    }
}
