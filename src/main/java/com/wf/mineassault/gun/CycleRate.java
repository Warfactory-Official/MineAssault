package com.wf.mineassault.gun;

import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;

/**
 * Cyclic rate of the shot just fired: {@code mode rpm * attachments * heat * load * jitter}. Heat reads the stored
 * temperature (no cooling) => client / server differ by cooling over the latency only; jitter draws on the shot seed
 * (same seed => same value). Both sides; the server's cadence gate uses {@link #interval} of the previous shot.
 */
public final class CycleRate {
    private static final long JITTER_SALT = 0x6379636CL;

    private CycleRate() {
    }

    /** String gap: longer than this many of the gun's plain intervals => the next shot opens a new string. */
    static final double STRING_GAP = 1.2;

    /** rpm of the gap after a shot, {@code after} = state after it; no jitter, no {@link GunDef.Cycle#leadRpm}. */
    public static float nominal(GunDef def, GunState after) {
        return nominal(def, after, Integer.MAX_VALUE);
    }

    /** {@link #nominal} after shot {@code string} (0-based) of its string: AUTO lead shots at the lead rate. */
    public static float nominal(GunDef def, GunState after, int string) {
        GunDef.Cycle c = def.cycle();
        float base = lead(c, after, string) ? c.leadRpm() : c.modes().getOrDefault(after.mode(), def.rpm());
        float factor = 1;
        if (c.heat() != 0) {
            var spec = def.barrel();
            float span = spec.max() - BarrelState.AMBIENT;
            float hot = span <= 0 ? 0 : Math.clamp((after.barrel().temp() - BarrelState.AMBIENT) / span, 0, 1);
            factor += c.heat() * hot;
        }
        if (c.load() != 0) {
            factor -= c.load() * GunLogic.roundsLeft(def, after) / 100F;
        }
        factor = Math.clamp(factor, GunDef.Cycle.MIN_FACTOR, GunDef.Cycle.MAX_FACTOR);
        return Stats.eval(after, Stat.RPM, base) * factor;
    }

    private static boolean lead(GunDef.Cycle c, GunState after, int string) {
        return c.leadShots() > 0 && after.mode() == GunDef.FireMode.AUTO && string < c.leadShots() - 1;
    }

    public static float rpm(GunDef def, GunState after, long seed) {
        return rpm(def, after, seed, Integer.MAX_VALUE);
    }

    public static float rpm(GunDef def, GunState after, long seed, int string) {
        float jitter = def.cycle().jitter();
        float rpm = nominal(def, after, string);
        return jitter == 0 ? rpm : rpm * (1 + jitter * (2 * (float) GunLogic.unit(seed ^ JITTER_SALT) - 1));
    }

    /** Client ticks between this shot and the next. */
    public static double interval(GunDef def, GunState after, long seed) {
        return FireMath.interval(rpm(def, after, seed));
    }

    /** Client ticks after shot {@code string} of its string ({@link #string}). */
    public static double interval(GunDef def, GunState after, long seed, int string) {
        return FireMath.interval(rpm(def, after, seed, string));
    }

    /**
     * Index of the shot at {@code t} in its string: 0 after a gap past {@link #STRING_GAP} plain intervals (or none
     * before), else {@code previous + 1}. Client and server both from the shot times => same lead decisions.
     */
    public static int string(GunDef def, GunState after, double lastShot, double t, int previous) {
        return Double.isNaN(lastShot) || t - lastShot > STRING_GAP * FireMath.interval(nominal(def, after)) ? 0
                : previous + 1;
    }

    /** Shortest {@link #interval} the gun can show in {@code s}'s mode and fit: rate budget, first-shot cadence. */
    public static double fastest(GunDef def, GunState s) {
        return FireMath.interval(nominal(def, s, 0) * (1 + def.cycle().jitter()));
    }
}
