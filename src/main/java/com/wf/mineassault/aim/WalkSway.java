package com.wf.mineassault.aim;

import org.joml.Vector3f;

import java.util.Arrays;

/**
 * ADS footfall jolt, degrees {@code [yaw, pitch]}: each step (integer {@code walkDist}, vanilla bob's foot strike)
 * kicks the aim, critically damped back: {@code peak * x e^(1-x)}, {@code x = age / RISE_TICKS}. Yaw alternates
 * feet, pitch dips. Client only, unseeded by the server => server widens its band by {@link #BOUND} while moving.
 * {@link #shift}: gun off the eye, same kicks, slower ({@link #SHIFT_RISE_TICKS}) => sight picture misaligned; bore
 * direction kept, shots unaffected.
 */
public final class WalkSway {
    static final float YAW_DEG = 0.2F;
    static final float PITCH_DEG = 0.15F;
    /** View m: lateral with the yaw kick, vertical down. */
    static final float SHIFT_X = 0.004F;
    static final float SHIFT_Y = 0.003F;
    /** Kick peak delay, ticks. */
    static final float RISE_TICKS = 2.5F;
    static final float SHIFT_RISE_TICKS = 4F;
    /** Vanilla walk, blocks/tick: full kick at or above. */
    static final float WALK = 0.216F;
    static final int KEEP = 3;
    /** Aim kick below 1% of peak: {@code 8 e^-7 < 0.01}. */
    public static final int SETTLE_TICKS = (int) (8 * RISE_TICKS);
    /** Upper bound of {@code |offset|}: every kept kick at peak. */
    public static final float BOUND = KEEP * (float) Math.hypot(YAW_DEG, PITCH_DEG);

    private final double[] at = new double[KEEP];
    private final float[] yaw = new float[KEEP];
    private final float[] pitch = new float[KEEP];
    private final float[] dx = new float[KEEP];
    private final float[] dy = new float[KEEP];
    private int next;
    private long step;

    /**
     * One tick of walking, {@code walkDist} {@code walkO -> walk}, {@code walkO} at {@code time}; {@code speed}:
     * horizontal blocks this tick; {@code gain}: ADS x stance. At or below {@code minSpeed} no kick.
     */
    public void tick(float walkO, float walk, double time, float speed, float minSpeed, float gain, long seed) {
        if (speed <= minSpeed || gain <= 0) {
            return;
        }
        float g = gain * Math.min(speed / WALK, 1);
        for (long k = (long) Math.floor(walkO) + 1; k <= walk; k++) {
            float u = AimMath.unit(seed, 0x57E9, step);
            float v = AimMath.unit(seed, 0x57EA, step);
            float foot = (step & 1) == 0 ? 1 : -1;
            at[next] = time + (k - walkO) / (walk - walkO);
            yaw[next] = foot * g * YAW_DEG * (0.6F + 0.4F * u);
            pitch[next] = g * PITCH_DEG * (0.5F + 0.5F * v);
            dx[next] = foot * g * SHIFT_X * (0.5F + 0.5F * AimMath.unit(seed, 0x57EB, step));
            dy[next] = -g * SHIFT_Y * (0.5F + 0.5F * AimMath.unit(seed, 0x57EC, step));
            next = (next + 1) % KEEP;
            step++;
        }
    }

    /** Adds the offset at {@code time} (ticks, same clock as {@link #tick}). */
    public void add(double time, float[] out) {
        for (int i = 0; i < KEEP; i++) {
            float r = response((time - at[i]) / RISE_TICKS);
            out[0] += yaw[i] * r;
            out[1] += pitch[i] * r;
        }
    }

    /** Gun translation at {@code time}, view m ({@code +y} up), into {@code out} (z = 0). */
    public Vector3f shift(double time, Vector3f out) {
        out.zero();
        for (int i = 0; i < KEEP; i++) {
            float r = response((time - at[i]) / SHIFT_RISE_TICKS);
            out.x += dx[i] * r;
            out.y += dy[i] * r;
        }
        return out;
    }

    /** {@code x e^(1-x)}, 0 before the kick. */
    static float response(double x) {
        return x > 0 ? (float) (x * Math.exp(1 - x)) : 0;
    }

    public void reset() {
        Arrays.fill(yaw, 0);
        Arrays.fill(pitch, 0);
        Arrays.fill(dx, 0);
        Arrays.fill(dy, 0);
        Arrays.fill(at, 0);
        next = 0;
        step = 0;
    }
}
