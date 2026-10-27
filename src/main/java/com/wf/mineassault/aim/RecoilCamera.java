package com.wf.mineassault.aim;

import com.wf.mineassault.pack.def.GunDef;

/**
 * One shooter's recoil over a ring of recent shots, stepped per frame. Per shot: camera receives
 * {@code kick(t) - applied}, weapon leads by {@code total - applied} => camera + lead == total at every step.
 * Shot index = shots since {@link #reset}. Mutable, allocation-free.
 */
public final class RecoilCamera {
    static final int SHOTS = 32;

    private final float[] shotAt = new float[SHOTS];
    private final float[] fPitch = new float[SHOTS];
    private final float[] fYaw = new float[SHOTS];
    private final float[] applied = new float[SHOTS * 2];
    private final float[] total = new float[SHOTS * 2];
    private final float[] peak = new float[SHOTS];
    private final float[] roll = new float[SHOTS];
    private final float[] acc = new float[2];
    private final float[] tmp = new float[2];
    private int count;
    private float lastShot;
    private float prev = Float.NaN;

    public void reset() {
        count = 0;
        acc[0] = acc[1] = 0;
        prev = Float.NaN;
    }

    public int shots() {
        return count;
    }

    /** Seconds since the previous shot; infinite before the first. */
    public float gap(float now) {
        return count == 0 ? Float.POSITIVE_INFINITY : now - lastShot;
    }

    /** {@code visualGain}: scales {@link #spring} weights only. */
    public void shot(GunDef.Recoil r, long seed, float now, float pitchFactor, float yawFactor, float visualGain) {
        int k = count % SHOTS;
        shotAt[k] = now;
        fPitch[k] = pitchFactor;
        fYaw[k] = yawFactor;
        applied[2 * k] = applied[2 * k + 1] = 0;
        Recoil.total(r, count, seed, pitchFactor, yawFactor, tmp);
        total[2 * k] = tmp[0];
        total[2 * k + 1] = tmp[1];
        peak[k] = Recoil.peakPitch(r, count, seed, pitchFactor) * visualGain;
        float jitter = r.visual().roll().jitter();
        roll[k] = peak[k] * (1 + jitter * (2 * Recoil.draw(seed, count, Recoil.ROLL) - 1));
        if (Float.isNaN(prev)) {
            prev = now;
        }
        count++;
        lastShot = now;
    }

    /** Camera delta {@code [yaw, pitch]} degrees over {@code (previous step, now]}: kicks minus recovery. */
    public void step(GunDef.Recoil r, long seed, float now, float[] out) {
        out[0] = out[1] = 0;
        if (count == 0) {
            return;
        }
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.kick(r, i, seed, Math.max(0, now - shotAt[k]), fPitch[k], fYaw[k], tmp);
            out[0] += tmp[0] - applied[2 * k];
            out[1] += tmp[1] - applied[2 * k + 1];
            applied[2 * k] = tmp[0];
            applied[2 * k + 1] = tmp[1];
        }
        acc[0] += out[0] * r.human().pullFraction();
        acc[1] += out[1] * r.human().pullFraction();
        float f = Recoil.recovery(r, prev - lastShot, Math.max(0, now - prev));
        out[0] -= acc[0] * (1 - f);
        out[1] -= acc[1] * (1 - f);
        acc[0] *= f;
        acc[1] *= f;
        prev = now;
    }

    /** Weapon ahead of the camera, degrees {@code [yaw, pitch]}. */
    public void lead(float[] out) {
        out[0] = out[1] = 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            out[0] += total[2 * k] - applied[2 * k];
            out[1] += total[2 * k + 1] - applied[2 * k + 1];
        }
    }

    /**
     * Shot impulses at {@code now} through a damped spring ({@code omega} rad/s, {@code zeta < 1}): sum of weight x
     * {@code e^(-zeta omega t) sin(omega_d t)}, first peak 1; weight = {@link Recoil#peakPitch} (deg), {@code roll} =>
     * x per-shot draw {@code 1 +- jitter}. Closed form => frame-rate independent. Past {@code 8 / (zeta omega)} (< 4e-4) skipped.
     */
    public float spring(float now, float omega, float zeta, boolean roll) {
        float a = zeta * omega, b = omega * (float) Math.sqrt(1 - zeta * zeta);
        float tPeak = (float) Math.atan2(b, a) / b;
        float norm = 1 / ((float) Math.exp(-a * tPeak) * (float) Math.sin(b * tPeak));
        float sum = 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            float t = Math.max(0, now - shotAt[k]);
            if (a * t < 8) {
                sum += (roll ? this.roll[k] : peak[k]) * (float) Math.exp(-a * t) * (float) Math.sin(b * t);
            }
        }
        return sum * norm;
    }

    /** Muzzle flip of all active shots at {@code now}, added to {@code out} ({@code [yaw, pitch]}). */
    public void flipAt(GunDef.Recoil r, long seed, float now, float[] out) {
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.flip(r, i, seed, Math.max(0, now - shotAt[k]), fPitch[k], fYaw[k], out);
        }
    }

    /** Exact weapon lead at a shot or render time; independent of the last camera frame step. */
    public void leadAt(GunDef.Recoil r, long seed, float now, float[] out) {
        out[0] = out[1] = 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.lead(r, i, seed, Math.max(0, now - shotAt[k]), fPitch[k], fYaw[k], tmp);
            out[0] += tmp[0];
            out[1] += tmp[1];
        }
    }

    /** Sight/POI drift at a shot or render time: sum of each active shot's undecayed {@link Recoil#drift}. */
    public void driftAt(GunDef.Recoil r, long seed, float now, float[] out) {
        out[0] = out[1] = 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.drift(r, i, seed, Math.max(0, now - shotAt[k]), fPitch[k], fYaw[k], tmp);
            out[0] += tmp[0];
            out[1] += tmp[1];
        }
    }
}
