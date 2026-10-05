package com.wf.mineassault.pack.def;

/** Visible laser: beam from every model {@code laser} interface along its -Z; {@code color} RGB, {@code range} m. */
public record Laser(int color, float range) {
    public static final float RANGE_M = 128;
}
