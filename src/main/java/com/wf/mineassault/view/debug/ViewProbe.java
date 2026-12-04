package com.wf.mineassault.view.debug;

import com.wf.mineassault.view.WeaponPose;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.round.api.KineticPreset;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/** Harness counters and toggles of {@code view}. */
public final class ViewProbe implements ViewObserver {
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

    @Override
    public void frameBegin() {
        muzzleValid = false;
    }

    @Override
    public void muzzleValid(boolean valid) {
        muzzleValid = valid;
    }

    @Override
    public void handNear(float metres) {
        handNear = metres;
    }

    @Override
    public void ownShot(LocalPlayer p, int seq, Vec3 origin, Vec3 dir, double speed, KineticPreset preset, Vec3 aim) {
        BarrelProbe.shot(p, seq, origin, dir, speed, preset, aim);
    }

    @Override
    public void muzzleDrawn(Vec3 muzzle, Vector3fc dir) {
        BarrelProbe.drawn(muzzle, new Vec3(dir.x(), dir.y(), dir.z()));
    }

    @Override
    public void handTimings(long partsNanos, long poseNanos, long handNanos) {
        this.partsNanos += partsNanos;
        this.poseNanos += poseNanos;
        this.handNanos += handNanos;
        handFrames++;
    }

    @Override
    public void clearanceRun() {
        clearRuns++;
    }

    @Override
    public void ladderResidual(float degrees) {
        ladderResidualDeg = degrees;
    }

    @Override
    public void reticleImage(float px) {
        imagePx = px;
    }

    @Override
    public boolean barrelSampling() {
        return barrelOn;
    }

    @Override
    public boolean beltResetPending() {
        return beltReset;
    }

    @Override
    public void beltChain(BeltChain chain) {
        beltReset = false;
    }
}
