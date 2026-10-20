package com.wf.mineassault.aim;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.pack.def.GunDef;

import java.util.List;

/**
 * Recoil per PACK_FORMAT {@code recoil}; outputs {@code [yaw, pitch]} degrees, MC signs (muzzle climb = negative
 * pitch). Shot {@code i}'s draws are seeded by {@code (seed, i)} => server recomputes.
 * <ul>
 * <li>camera: {@link #kick} over time, summed over shots; decays by {@link #recovery}.</li>
 * <li>weapon offset: {@link #lead} = {@link #total} - {@link #kick}; weapon jumps to the final kick, camera follows.</li>
 * <li>sight/POI drift: {@link #drift} = {@link #total} held, then decayed by {@link #recovery}; sums across
 * overlapping shots => grows under sustained fire, outlives {@link #lead}'s settle.</li>
 * </ul>
 */
public final class Recoil {
    private static final int PITCH = 0;
    private static final int YAW = 1;
    /** Visual roll draw ({@link RecoilCamera#spring}); never reaches the shot. */
    static final int ROLL = 2;

    private Recoil() {
    }

    /** Piecewise-linear over {@code lerp(min, max, u)}; before the first key its value, past the last held. */
    public static float curve(List<GunDef.CurveKey> keys, float u, float t) {
        GunDef.CurveKey k0 = keys.getFirst();
        if (t <= k0.time()) {
            return value(k0, u);
        }
        for (int i = 1; i < keys.size(); i++) {
            GunDef.CurveKey k1 = keys.get(i);
            if (t < k1.time()) {
                float f = (t - k0.time()) / (k1.time() - k0.time());
                float v0 = value(k0, u);
                return v0 + (value(k1, u) - v0) * f;
            }
            k0 = k1;
        }
        return value(k0, u);
    }

    private static float value(GunDef.CurveKey k, float u) {
        return k.min() + (k.max() - k.min()) * u;
    }

    public static float draw(long seed, int shot, int axis) {
        return AimMath.unit(seed, shot, axis);
    }

    static final float RESTED = 0.7F;
    static final float BIPOD = 0.4F;

    public static float pitchFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * rest(rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> r.pronePitch();
        };
    }

    public static float yawFactor(GunDef.Recoil r, float ads, Posture p, Rest rest) {
        return (1 + (r.ads() - 1) * ads) * rest(rest) * switch (p) {
            case STAND -> 1.0F;
            case KNEEL -> r.kneel();
            case PRONE, DOWNED -> r.proneYaw();
        };
    }

    private static float rest(Rest r) {
        return r == Rest.BIPOD ? BIPOD : r == Rest.RESTED ? RESTED : 1.0F;
    }

    /** Camera offset of shot {@code shot}, {@code t} s after it. */
    public static void kick(GunDef.Recoil r, int shot, long seed, float t, float fPitch, float fYaw, float[] out) {
        out[0] = fYaw * curve(r.yaw(), draw(seed, shot, YAW), t);
        out[1] = -fPitch * curve(r.pitch(), draw(seed, shot, PITCH), t);
    }

    /** {@code recoil(shotIndex, def)}: the settled kick of shot {@code shot}. */
    public static void total(GunDef.Recoil r, int shot, long seed, float fPitch, float fYaw, float[] out) {
        kick(r, shot, seed, Float.POSITIVE_INFINITY, fPitch, fYaw, out);
    }

    /** Largest |pitch| of shot {@code shot}'s curve, deg (TACZ curves settle at 0). */
    public static float peakPitch(GunDef.Recoil r, int shot, long seed, float fPitch) {
        float u = draw(seed, shot, PITCH), peak = 0;
        for (GunDef.CurveKey k : r.pitch()) {
            peak = Math.max(peak, Math.abs(value(k, u)));
        }
        return fPitch * peak;
    }

    /** Weapon ahead of the camera {@code t} s after shot {@code shot}; 0 once the curve settles. */
    public static void lead(GunDef.Recoil r, int shot, long seed, float t, float fPitch, float fYaw, float[] out) {
        float yaw = fYaw * curve(r.yaw(), draw(seed, shot, YAW), Float.POSITIVE_INFINITY);
        float pitch = -fPitch * curve(r.pitch(), draw(seed, shot, PITCH), Float.POSITIVE_INFINITY);
        kick(r, shot, seed, t, fPitch, fYaw, out);
        out[0] = yaw - out[0];
        out[1] = pitch - out[1];
    }

    /** Factor on the accumulated offset over {@code [since, since + dt]} s after the last shot. */
    public static float recovery(GunDef.Recoil r, float since, float dt) {
        float active = Math.min(dt, since + dt - r.recoveryDelay());
        return active <= 0 ? 1.0F : (float) Math.exp(-r.recoveryRate() * active);
    }

    /** Shot {@code shot}'s {@link #total}, held then decayed by {@link #recovery} over the {@code t} s since. */
    public static void drift(GunDef.Recoil r, int shot, long seed, float t, float fPitch, float fYaw, float[] out) {
        total(r, shot, seed, fPitch, fYaw, out);
        float f = recovery(r, 0, t);
        out[0] *= f;
        out[1] *= f;
    }
}
