package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.fire.TriggerClock;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Trigger -> shots due in {@code [clock, clock + 1)} at the fractional rpm accumulator: SEMI (and alt) one per press,
 * BURST {@code burst} per press, AUTO while held; none before the trigger's readiness ({@link TriggerClock#ready}:
 * pull, spin); charge => one on release (or overcharge). Each shot = {@code volley} rounds at one sub-tick. One packet
 * per tick, {@link FireShot#MAX_SHOTS} at most. Client thread. Misfire => no more shots until the next press. Dry /
 * empty => burst ends.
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

    /** {@code interval}: ticks to the next shot, {@code after} state after it; {@code charge}: 0..1, 1 = no charge. */
    record Fired(int index, FireShot.Shot shot, GunLogic.Shot logic, GunState before, GunState after, float sub,
                 double interval, float charge) {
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

    /**
     * {@code w}, {@code s}: armed weapon and its state; {@code eff}: its shot mechanics; {@code tc}: this trigger's
     * clock, edged by the caller this tick before; {@code alt}: alt-fire (one per press).
     */
    Result tick(boolean trigger, boolean sprinting, long clock, GunDef w, GunState s, Mechanics.Effective eff,
                TriggerClock tc, boolean alt, Sink sink) {
        boolean press = trigger && !triggerWas;
        boolean release = !trigger && triggerWas;
        triggerWas = trigger;
        if (press) {
            burstLeft = !alt && s.mode() == GunDef.FireMode.BURST ? w.burst() : 1;
            misfired = false;
            pressPending = true;
        }
        if (eff.trigger() instanceof Mechanics.Trigger.Charge c) {
            return charge(trigger, release, sprinting, clock, w, s, eff, c, tc, sink);
        }
        boolean auto = !alt && s.mode() == GunDef.FireMode.AUTO;
        if (!trigger || !auto && burstLeft == 0 || misfired || nextShot < clock) {
            nextShot = Math.max(nextShot, clock);
        }
        if (!trigger || !auto && burstLeft == 0 || misfired) {
            return Result.NONE;
        }
        if (sprinting) {
            return new Result(List.of(), null, true);
        }
        double ready = tc.ready(eff.trigger());
        if (Double.isNaN(ready)) {
            return Result.NONE;
        }
        nextShot = Math.max(nextShot, ready);
        List<FireShot.Shot> out = new ArrayList<>();
        while (nextShot < clock + 1 && (auto || burstLeft > 0) && out.size() + eff.volley() <= FireShot.MAX_SHOTS) {
            float sub = Math.min((float) (nextShot - clock), SUB_MAX);
            GunState after = volley(clock, sub, w, s, eff.volley(), 1, pressPending && out.isEmpty(), out, sink);
            pressPending = false;
            if (after == null) {
                burstLeft = 0;
                break;
            }
            s = after;
            nextShot += lastInterval;
            if (!auto) {
                burstLeft--;
            }
            if (misfired) {
                break;
            }
        }
        if (!auto && burstLeft == 0 && !out.isEmpty()) {
            tc.shot(eff.trigger(), s.mode(), alt);
        }
        return out.isEmpty() ? Result.NONE : new Result(List.copyOf(out), s, false);
    }

    /** Release (or overcharge) fires one shot at charge {@code tc.charge}; under {@code min} => none. */
    private Result charge(boolean trigger, boolean release, boolean sprinting, long clock, GunDef w, GunState s,
                         Mechanics.Effective eff, Mechanics.Trigger.Charge c, TriggerClock tc, Sink sink) {
        nextShot = Math.max(nextShot, clock);
        double press = tc.pressT();
        if (Double.isNaN(press) || misfired) {
            return Result.NONE;
        }
        double at;
        if (release) {
            at = clock;
        } else if (trigger && c.overcharge() > 0 && press + c.overcharge() * 20 < clock + 1) {
            at = Math.max(clock, press + c.overcharge() * 20);
        } else {
            return Result.NONE;
        }
        if (sprinting) {
            tc.spend();
            return new Result(List.of(), null, true);
        }
        if (at < nextShot || tc.charge(at, c) < c.min()) {
            tc.spend();
            return Result.NONE;
        }
        List<FireShot.Shot> out = new ArrayList<>();
        float sub = Math.min((float) (at - clock), SUB_MAX);
        GunState after = volley(clock, sub, w, s, eff.volley(), (float) tc.charge(clock + (double) sub, c), true,
                out, sink);
        tc.spend();
        if (after == null) {
            return out.isEmpty() ? Result.NONE : new Result(List.copyOf(out), s, false);
        }
        nextShot = clock + (double) sub + lastInterval;
        return new Result(List.copyOf(out), after, false);
    }

    private double lastInterval;
    /** No shot tried since the press: a dry shot clicks (a pull ends on the hammer falling). */
    private boolean pressPending;

    /**
     * {@code n} rounds at {@code sub}; null => dry before any (or misfire on the first). Sets {@link #lastInterval},
     * {@link #misfired}.
     */
    @Nullable
    private GunState volley(long clock, float sub, GunDef w, GunState s, int n, float charge, boolean first,
                            List<FireShot.Shot> out, Sink sink) {
        double interval = 0;
        for (int v = 0; v < n; v++) {
            long seed = sink.seed(out.size());
            GunLogic.Shot sh = sink.fire(w, s, seed);
            if (sh == null) {
                sink.dry(s, first && out.isEmpty());
                return v == 0 ? null : s;
            }
            FireShot.Shot shot = sink.sample(sub, s, sh);
            if (sh.misfire()) {
                sink.misfired();
                out.add(shot);
                misfired = true;
                return v == 0 ? null : s;
            }
            GunState before = s;
            s = sh.after();
            if (v == 0) {
                double at = clock + (double) sub;
                string = CycleRate.string(w, s, lastShotAt, at, string);
                lastShotAt = at;
                interval = CycleRate.interval(w, s, seed, string);
            }
            sink.fired(new Fired(out.size(), shot, sh, before, s, sub, interval, charge));
            out.add(shot);
        }
        lastInterval = interval;
        return s;
    }
}
