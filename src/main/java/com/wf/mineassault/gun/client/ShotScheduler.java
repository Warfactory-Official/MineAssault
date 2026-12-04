package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Trigger -> shots due in {@code [clock, clock + 1)} at the fractional rpm accumulator: SEMI one per press, BURST
 * {@code burst} per press, AUTO while held. One packet per tick, {@link FireShot#MAX_SHOTS} at most. Client thread.
 * Misfire => no more shots until the next press. Dry / empty => burst ends.
 */
final class ShotScheduler {
    interface Sink {
        /** Server-identical roll of the {@code index}-th shot of this tick's packet. */
        long seed(int index);

        GunLogic.Shot fire(GunDef w, GunState s, long seed);

        /** Aim, origin, cone of a due shot {@code sub} ticks into the tick, fired from {@code s}. */
        FireShot.Shot sample(float sub, GunState s, GunLogic.Shot sh);

        /** Nothing to fire; {@code first}: no shot of this tick before it, on a fresh press. */
        void dry(GunState s, boolean first);

        /** The sampled shot is a misfire; it is sent. */
        void misfired();

        void fired(Fired f);
    }

    /** {@code interval}: ticks to the next shot, {@code after} state after it. */
    record Fired(int index, FireShot.Shot shot, GunLogic.Shot logic, GunState before, GunState after, float sub,
                 double interval) {
    }

    /** {@code state}: armed state after the last fired shot. {@code cancelSprint}: pull refused, no shots. */
    record Result(List<FireShot.Shot> shots, @Nullable GunState state, boolean cancelSprint) {
        static final Result NONE = new Result(List.of(), null, false);
    }

    static final float SUB_MAX = 0x1.fffffep-1F;

    private double nextShot;
    private double lastShotAt = Double.NaN;
    private int string;
    private boolean triggerWas;
    private int burstLeft;
    private boolean misfired;

    void reset() {
        nextShot = 0;
        triggerWas = false;
    }

    /** Equip: next pull needs a fresh press. */
    void equip() {
        triggerWas = true;
        burstLeft = 0;
        misfired = false;
    }

    /** Cadence restarts: no shot is owed from before. */
    void floor(long clock) {
        nextShot = Math.max(nextShot, clock);
    }

    /** {@code w}, {@code s}: armed weapon and its state. */
    Result tick(boolean trigger, boolean sprinting, long clock, GunDef w, GunState s, Sink sink) {
        boolean press = trigger && !triggerWas;
        triggerWas = trigger;
        if (press) {
            burstLeft = s.mode() == GunDef.FireMode.BURST ? w.burst() : 1;
            misfired = false;
        }
        boolean auto = s.mode() == GunDef.FireMode.AUTO;
        if (!trigger || !auto && burstLeft == 0 || misfired || nextShot < clock) {
            nextShot = Math.max(nextShot, clock);
        }
        if (!trigger || !auto && burstLeft == 0 || misfired) {
            return Result.NONE;
        }
        if (sprinting) {
            return new Result(List.of(), null, true);
        }
        List<FireShot.Shot> out = new ArrayList<>();
        while (nextShot < clock + 1 && (auto || burstLeft > 0) && out.size() < FireShot.MAX_SHOTS) {
            long seed = sink.seed(out.size());
            GunLogic.Shot sh = sink.fire(w, s, seed);
            if (sh == null) {
                sink.dry(s, press && out.isEmpty());
                burstLeft = 0;
                break;
            }
            float sub = Math.min((float) (nextShot - clock), SUB_MAX);
            FireShot.Shot shot = sink.sample(sub, s, sh);
            if (sh.misfire()) {
                sink.misfired();
                out.add(shot);
                burstLeft = 0;
                misfired = true;
                break;
            }
            GunState before = s;
            s = sh.after();
            double at = clock + (double) sub;
            string = CycleRate.string(w, s, lastShotAt, at, string);
            lastShotAt = at;
            double interval = CycleRate.interval(w, s, seed, string);
            sink.fired(new Fired(out.size(), shot, sh, before, s, sub, interval));
            out.add(shot);
            nextShot += interval;
            if (!auto) {
                burstLeft--;
            }
        }
        return out.isEmpty() ? Result.NONE : new Result(List.copyOf(out), s, false);
    }
}
