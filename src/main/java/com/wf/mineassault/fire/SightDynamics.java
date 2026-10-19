package com.wf.mineassault.fire;

import com.wf.mineassault.attach.Sights;
import net.minecraft.world.phys.Vec3;

/**
 * Angular flex/drift between a recoiling weapon and its sight: {@code recoil} transient per shot, {@code drift}
 * sustained under rapid fire ({@link com.wf.mineassault.aim.Recoil#lead}/{@link com.wf.mineassault.aim.Recoil#drift}).
 * The same two angles move the visible reticle and the ballistic zero target. The server bounds the reported angles
 * against its recoil history.
 */
public final class SightDynamics {
    public static final float MAX_STATIC_DEG = 0.25F;
    public static final float MAX_FLEX_DEG = 0.3F;
    public static final float MAX_DRIFT_DEG = 0.5F;
    public static final float MAX_DEG = MAX_STATIC_DEG + MAX_FLEX_DEG + MAX_DRIFT_DEG;
    private static final float REPORT_SLACK_DEG = 0.05F;

    private SightDynamics() {
    }

    /** Sight-axis yaw right and pitch up, degrees, in the upright sight frame. */
    public static void angles(Sights.Sight sight, float recoilYaw, float recoilPitch, float driftYaw,
                              float driftPitch, float[] out) {
        float gain = sight.path() == null || sight.weapon() ? 0
                : Math.clamp(0.014F * sight.heightOverBore() / 60F, 0.006F, 0.025F);
        out[0] = sight.misalignmentYaw() + Math.clamp(-recoilYaw * gain, -MAX_FLEX_DEG, MAX_FLEX_DEG)
                + Math.clamp(-driftYaw * gain, -MAX_DRIFT_DEG, MAX_DRIFT_DEG);
        out[1] = sight.misalignmentPitch() + Math.clamp(-recoilPitch * gain, -MAX_FLEX_DEG, MAX_FLEX_DEG)
                + Math.clamp(-driftPitch * gain, -MAX_DRIFT_DEG, MAX_DRIFT_DEG);
    }

    /** Server accepts ADS timing uncertainty between its low and high recoil/drift envelopes. */
    public static boolean matches(Sights.Sight sight, float[] leadLo, float[] leadHi, float[] driftLo,
                                  float[] driftHi, float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(yaw) > MAX_DEG
                || Math.abs(pitch) > MAX_DEG) {
            return false;
        }
        float[] lo = new float[2], hi = new float[2];
        angles(sight, leadLo[0], leadLo[1], driftLo[0], driftLo[1], lo);
        angles(sight, leadHi[0], leadHi[1], driftHi[0], driftHi[1], hi);
        return within(yaw, lo[0], hi[0]) && within(pitch, lo[1], hi[1]);
    }

    private static boolean within(float v, float a, float b) {
        return v >= Math.min(a, b) - REPORT_SLACK_DEG && v <= Math.max(a, b) + REPORT_SLACK_DEG;
    }

    /** Rotate the sight ray by small yaw-right / pitch-up angles before ballistic zeroing. */
    public static Vec3 ray(Vec3 sight, float yawDeg, float pitchDeg) {
        Vec3 aim = sight.normalize();
        Vec3 right = Math.abs(aim.y) > 0.999 ? new Vec3(1, 0, 0) : aim.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = right.cross(aim);
        return aim.add(right.scale(Math.tan(Math.toRadians(yawDeg))))
                .add(up.scale(Math.tan(Math.toRadians(pitchDeg)))).normalize();
    }
}
