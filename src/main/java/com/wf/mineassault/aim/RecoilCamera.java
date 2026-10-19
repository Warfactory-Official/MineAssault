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

    public void shot(GunDef.Recoil r, long seed, float now, float pitchFactor, float yawFactor) {
        int k = count % SHOTS;
        shotAt[k] = now;
        fPitch[k] = pitchFactor;
        fYaw[k] = yawFactor;
        applied[2 * k] = applied[2 * k + 1] = 0;
        Recoil.total(r, count, seed, pitchFactor, yawFactor, tmp);
        total[2 * k] = tmp[0];
        total[2 * k + 1] = tmp[1];
        peak[k] = Recoil.peakPitch(r, count, seed, pitchFactor);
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
        acc[0] += out[0];
        acc[1] += out[1];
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
     * Shot impulses at {@code now}: sum of {@link Recoil#peakPitch} (deg) x {@code (t / tau) e^(1 - t / tau)} (peak 1 at
     * {@code tau}, < 1e-3 past 10 tau).
     */
    public float impulse(float now, float tau) {
        float sum = 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            float u = Math.max(0, now - shotAt[k]) / tau;
            if (u < 10) {
                sum += peak[k] * u * (float) Math.exp(1 - u);
            }
        }
        return sum;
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
