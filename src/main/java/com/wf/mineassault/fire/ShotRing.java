package com.wf.mineassault.fire;

import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.pack.def.GunDef;

/**
 * Server copy of the shooter's recent shots for the recoil lead: time + factors at both ADS bounds. Shot index =
 * shots since {@link #reset} (equip / slot change), as the client's {@code RecoilCamera}.
 */
final class ShotRing {
    static final int SHOTS = 32;

    private final double[] at = new double[SHOTS];
    /** {@code [pitchLo, yawLo, pitchHi, yawHi]} per shot. */
    private final float[] factors = new float[SHOTS * 4];
    private final float[] tmp = new float[2];
    private int count;

    void reset() {
        count = 0;
    }

    int shots() {
        return count;
    }

    /** Seconds since the previous shot; infinite before the first. */
    float gap(double t) {
        return count == 0 ? Float.POSITIVE_INFINITY : (float) ((t - at[(count - 1) % SHOTS]) / 20.0);
    }

    void add(double t, float pitchLo, float yawLo, float pitchHi, float yawHi) {
        int k = count % SHOTS;
        at[k] = t;
        factors[4 * k] = pitchLo;
        factors[4 * k + 1] = yawLo;
        factors[4 * k + 2] = pitchHi;
        factors[4 * k + 3] = yawHi;
        count++;
    }

    /** Weapon lead {@code [yaw, pitch]} at time {@code t} (ticks) from earlier shots; {@code hi}: ADS-high factors. */
    void lead(GunDef.Recoil r, long seed, double t, boolean hi, float[] out) {
        out[0] = out[1] = 0;
        int f = hi ? 2 : 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.lead(r, i, seed, (float) ((t - at[k]) / 20.0), factors[4 * k + f], factors[4 * k + f + 1], tmp);
            out[0] += tmp[0];
            out[1] += tmp[1];
        }
    }

    /** Sight/POI drift {@code [yaw, pitch]} at time {@code t} (ticks); {@code hi}: ADS-high factors. */
    void drift(GunDef.Recoil r, long seed, double t, boolean hi, float[] out) {
        out[0] = out[1] = 0;
        int f = hi ? 2 : 0;
        for (int i = Math.max(0, count - SHOTS); i < count; i++) {
            int k = i % SHOTS;
            Recoil.drift(r, i, seed, (float) ((t - at[k]) / 20.0), factors[4 * k + f], factors[4 * k + f + 1], tmp);
            out[0] += tmp[0];
            out[1] += tmp[1];
        }
    }
}
