package com.wf.mineassault.view.debug;

import com.wf.mineassault.view.WeaponPose;

/** Harness counters and toggles of {@code view}. */
public final class ViewProbe {
    public static final ViewProbe PROBE = new ViewProbe();

    public int clearRuns;
    /** This frame's hand near plane, m. */
    public float handNear = WeaponPose.HAND_NEAR;
    /** {@code ViewmodelRenderer.MUZZLE} valid this frame. */
    public boolean muzzleValid;
    /** CPU of the drawn-gun hand pass (pose, submits, arms, FX), summed; frames; row 15 parts of it; row 14 wall + pose + arm IK + near scale + crosshair. */
    public long handNanos, poseNanos, partsNanos;
    public int handFrames;
    /** Last ladder turn, deg (marks vs solver). */
    public float ladderResidualDeg;
    /** {@link BarrelProbe} sampling on; shots finished; sight-line range, m. */
    public volatile boolean barrelOn;
    public volatile int barrelFinished;
    public double expectRange = 50;
    /** Last drawn reticle image width, window px. */
    public float imagePx;
    /** Next {@code BeltView} belt rebuilds its chain (record needs one from creation). */
    public boolean beltReset;

    private ViewProbe() {
    }
}
