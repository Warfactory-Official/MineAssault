package com.wf.mineassault.fire;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics.Trigger;

/**
 * Trigger edges on the owner's clock (client ticks), both sides: the owner predicts from its key, the server replays
 * the owner's {@link TriggerInput} edges => same readiness, charge and spin per shot.
 */
public final class TriggerClock {
    /** Shot t vs readiness slack, ticks (float rounding of sub-tick). */
    static final double EPS = 1e-3;

    private boolean down;
    /** Last press; NaN none / spent by a charge shot. */
    private double pressT = Double.NaN;
    private double edgeT = Double.NaN;
    /** Spin level at {@link #edgeT}. */
    private double edgeSpin;

    public boolean down() {
        return down;
    }

    public double pressT() {
        return pressT;
    }

    /** Edge at {@code t}; same state => none. {@code trigger}: the armed one (spin rates). */
    public void edge(boolean down, double t, Trigger trigger) {
        if (down == this.down) {
            return;
        }
        edgeSpin = trigger instanceof Trigger.Windup w ? spin(t, w) : 0;
        edgeT = t;
        this.down = down;
        if (down) {
            pressT = t;
        }
    }

    public void reset() {
        down = false;
        pressT = edgeT = Double.NaN;
        edgeSpin = 0;
    }

    /** Spin 0..1 at {@code t >= edgeT}. */
    public double spin(double t, Trigger.Windup w) {
        if (Double.isNaN(edgeT)) {
            return 0;
        }
        double dt = (t - edgeT) / 20;
        return Math.clamp(down ? edgeSpin + dt / w.spinUp() : edgeSpin - dt / w.spinDown(), 0, 1);
    }

    /** Earliest shot t while held; NaN => not held / spent. */
    public double ready(Trigger trigger) {
        if (!down || Double.isNaN(pressT)) {
            return Double.NaN;
        }
        return switch (trigger) {
            case Trigger.Instant i -> pressT;
            case Trigger.Pull p -> pressT + p.time() * 20;
            case Trigger.Windup w -> edgeT + (1 - edgeSpin) * w.spinUp() * 20;
            case Trigger.Charge c -> pressT + c.min() * c.time() * 20;
        };
    }

    /** Charge 0..1 of a shot at {@code t}; NaN => no press. */
    public double charge(double t, Trigger.Charge c) {
        return Double.isNaN(pressT) ? Double.NaN : Math.clamp((t - pressT) / (c.time() * 20), 0, 1);
    }

    /** {@code t}: shot time. True => the trigger allows a shot there. Charge: one per press ({@link #spend}). */
    public boolean allows(Trigger trigger, double t) {
        return switch (trigger) {
            case Trigger.Instant i -> true;
            case Trigger.Pull p -> !Double.isNaN(pressT) && t >= pressT + p.time() * 20 - EPS;
            case Trigger.Windup w -> spin(t, w) >= 1 - EPS;
            case Trigger.Charge c -> !Double.isNaN(pressT) && t >= pressT + c.min() * c.time() * 20 - EPS;
        };
    }

    /** This press used up: next shot needs a new one. */
    public void spend() {
        pressT = Double.NaN;
    }

    /** After a shot (volley): charge => one per press; pull => one per press in semi / alt. */
    public void shot(Trigger trigger, GunDef.FireMode mode, boolean alt) {
        if (trigger instanceof Trigger.Charge || trigger instanceof Trigger.Pull && (alt || mode == GunDef.FireMode.SEMI)) {
            spend();
        }
    }
}
