package com.wf.mineassault.wear;

/** Failure chance per shot by condition {@code c}: {@code 0} at {@code c >= ok}, else {@code max ((ok - c) / ok)^k}. */
public record Curve(float ok, float max, float k) {
    public static final Curve DEFAULT = new Curve(0.6F, 0.5F, 2);

    public Curve {
        if (!(ok > 0 && ok <= 1) || !(max >= 0 && max <= 1) || !(k > 0)) {
            throw new IllegalArgumentException("curve " + ok + " " + max + " " + k);
        }
    }

    public float at(float c) {
        return c >= ok ? 0 : max * (float) Math.pow((ok - Math.max(c, 0)) / ok, k);
    }
}
