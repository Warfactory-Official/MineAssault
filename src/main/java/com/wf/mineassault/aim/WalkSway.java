package com.wf.mineassault.aim;

import org.joml.Vector3f;

import java.util.Arrays;
import com.wf.wflib.core.api.Seeded;

/**
 * ADS footfall jolt, degrees {@code [yaw, pitch]}: each step (integer {@code walkDist}, vanilla bob's foot strike)
 * kicks the aim, critically damped back: {@code peak * x e^(1-x)}, {@code x = age / RISE_TICKS}. Yaw alternates
 * feet, pitch dips. Client only, unseeded by the server => server widens its band by {@link #BOUND} while moving.
 * {@link #shift}: gun off the eye, same kicks, slower ({@link #SHIFT_RISE_TICKS}) => sight picture misaligned; bore
 * direction kept, shots unaffected.
 * {@link #impact}: jump takeoff (aim up) / landing (aim down, strength = fall speed) on the same two channels,
 * hip and ADS alike; much larger than a footfall.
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
    /** Landing at full strength, degrees; yaw random sign. */
    static final float LAND_PITCH_DEG = 3F;
    static final float LAND_YAW_DEG = 0.8F;
    /** Takeoff pitch, fraction of landing. */
    static final float JUMP_FRACTION = 0.4F;
    static final float LAND_SHIFT_Y = 0.04F;
    static final float LAND_SHIFT_X = 0.012F;
    /** Fall speed, blocks/tick, for full strength. */
    public static final float FULL_FALL = 0.8F;
    static final int IMPACT_KEEP = 2;
    /** Airborne or landed within this many ticks => {@link #air} > 0. */
    public static final int LAND_TICKS = 8;
    /** Extra recoil / spread fraction at {@link #air} 1. */
    public static final float AIR_RECOIL = 0.75F;
    public static final float AIR_SPREAD = 1.5F;
    /** Aim kick below 1% of peak: {@code 8 e^-7 < 0.01}. */
    public static final int SETTLE_TICKS = (int) (8 * RISE_TICKS);
    /** Upper bound of {@code |offset|}: every kept kick at peak. */
    public static final float BOUND = KEEP * (float) Math.hypot(YAW_DEG, PITCH_DEG);
    /** Upper bound of {@code |offset|} from impacts: both kept at full landing. */
    public static final float IMPACT_BOUND = IMPACT_KEEP * (float) Math.hypot(LAND_YAW_DEG, LAND_PITCH_DEG);

    private final double[] at = new double[KEEP];
    private final float[] yaw = new float[KEEP];
    private final float[] pitch = new float[KEEP];
    private final float[] dx = new float[KEEP];
    private final float[] dy = new float[KEEP];
    private int next;
    private long step;
    private final double[] impactAt = new double[IMPACT_KEEP];
    private final float[] impactYaw = new float[IMPACT_KEEP];
    private final float[] impactPitch = new float[IMPACT_KEEP];
    private final float[] impactDx = new float[IMPACT_KEEP];
    private final float[] impactDy = new float[IMPACT_KEEP];
    private int impactNext;
    private long impacts;

    /**
     * Landing ({@code up} false) or takeoff of {@code strength} [0, 1] at {@code time}. Ground-contact edge only:
     * independent of ADS and speed.
     */
    public void impact(double time, float strength, boolean up, long seed) {
        float k = Math.clamp(strength, 0, 1) * (up ? JUMP_FRACTION : 1);
        float side = Seeded.unit(seed, 0x57ED, impacts) < 0.5F ? -1 : 1;
        float v = 0.5F + 0.5F * Seeded.unit(seed, 0x57EE, impacts);
        int i = impactNext;
        impactAt[i] = time;
        impactYaw[i] = side * k * LAND_YAW_DEG * v;
        impactPitch[i] = (up ? -1 : 1) * k * LAND_PITCH_DEG;
        impactDx[i] = side * k * LAND_SHIFT_X * v;
        impactDy[i] = (up ? 0.5F : -1) * k * LAND_SHIFT_Y;
        impactNext = (i + 1) % IMPACT_KEEP;
        impacts++;
    }

    /** Recoil / spread gain input: 1 airborne, falling to 0 over {@link #LAND_TICKS} after landing. */
    public static float air(boolean onGround, int sinceLanding) {
        return onGround ? Math.max(0, 1 - (float) sinceLanding / LAND_TICKS) : 1;
    }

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
            float u = Seeded.unit(seed, 0x57E9, step);
            float v = Seeded.unit(seed, 0x57EA, step);
            float foot = (step & 1) == 0 ? 1 : -1;
            at[next] = time + (k - walkO) / (walk - walkO);
            yaw[next] = foot * g * YAW_DEG * (0.6F + 0.4F * u);
            pitch[next] = g * PITCH_DEG * (0.5F + 0.5F * v);
            dx[next] = foot * g * SHIFT_X * (0.5F + 0.5F * Seeded.unit(seed, 0x57EB, step));
            dy[next] = -g * SHIFT_Y * (0.5F + 0.5F * Seeded.unit(seed, 0x57EC, step));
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
        for (int i = 0; i < IMPACT_KEEP; i++) {
            float r = response((time - impactAt[i]) / RISE_TICKS);
            out[0] += impactYaw[i] * r;
            out[1] += impactPitch[i] * r;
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
        for (int i = 0; i < IMPACT_KEEP; i++) {
            float r = response((time - impactAt[i]) / SHIFT_RISE_TICKS);
            out.x += impactDx[i] * r;
            out.y += impactDy[i] * r;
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
        Arrays.fill(impactYaw, 0);
        Arrays.fill(impactPitch, 0);
        Arrays.fill(impactDx, 0);
        Arrays.fill(impactDy, 0);
        Arrays.fill(impactAt, 0);
        impactNext = 0;
        impacts = 0;
        next = 0;
        step = 0;
    }
}
