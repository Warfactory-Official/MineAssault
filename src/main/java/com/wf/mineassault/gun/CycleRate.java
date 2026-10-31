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

    /** rpm of the gap after a shot, {@code after} = state after it; no jitter. */
    public static float nominal(GunDef def, GunState after) {
        GunDef.Cycle c = def.cycle();
        float base = c.modes().getOrDefault(after.mode(), def.rpm());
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

    public static float rpm(GunDef def, GunState after, long seed) {
        float jitter = def.cycle().jitter();
        float rpm = nominal(def, after);
        return jitter == 0 ? rpm : rpm * (1 + jitter * (2 * (float) GunLogic.unit(seed ^ JITTER_SALT) - 1));
    }

    /** Client ticks between this shot and the next. */
    public static double interval(GunDef def, GunState after, long seed) {
        return FireMath.interval(rpm(def, after, seed));
    }

    /** Shortest {@link #interval} the gun can show in {@code s}'s mode and fit: rate budget, first-shot cadence. */
    public static double fastest(GunDef def, GunState s) {
        return FireMath.interval(nominal(def, s) * (1 + def.cycle().jitter()));
    }
}
