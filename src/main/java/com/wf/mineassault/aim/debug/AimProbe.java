package com.wf.mineassault.aim.debug;

/** Harness readouts of {@code aim}. */
public final class AimProbe {
    public static final AimProbe PROBE = new AimProbe();

    /** Last rangefinder reading, m (0 = no return). */
    public float range;

    private AimProbe() {
    }
}
