package com.wf.mineassault.aim;

import net.minecraft.util.Mth;

/** Tick-stepped scalar with two ticks of history; frames lerp the last tick pair. */
public final class Smoothed {
    private float v;
    private float o;
    private float oo;

    public float v() {
        return v;
    }

    public float o() {
        return o;
    }

    /** Two ticks back. */
    public float oo() {
        return oo;
    }

    /** Smoothstep. */
    public static float ease(float x) {
        return x * x * (3 - 2 * x);
    }

    public float lerp(float pt) {
        return Mth.lerp(pt, o, v);
    }

    /** Value and history := {@code x}. */
    public Smoothed set(float x) {
        v = o = oo = x;
        return this;
    }

    /** History advances, value kept: follow with {@link #add} for a conditional change. */
    public Smoothed shift() {
        oo = o;
        o = v;
        return this;
    }

    public Smoothed add(float d) {
        v += d;
        return this;
    }

    /** Value := {@code x} one tick on. */
    public Smoothed put(float x) {
        shift();
        v = x;
        return this;
    }

    /** One tick of at most {@code rate} toward {@code to}. */
    public Smoothed step(float to, float rate) {
        shift();
        v = v < to ? Math.min(to, v + rate) : Math.max(to, v - rate);
        return this;
    }
}
