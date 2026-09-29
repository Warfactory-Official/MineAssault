package com.wf.mineassault.client.view;

import com.norwood.ahf.stance.Posture;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Weapon pose in camera view space (eye origin, -Z forward, +Y up, metres):
 * {@code T(sway) T(pv) Q T(-pv) R_tilt@b R_sprint@b T((1-a)(pocket - b_ads) + (0,0,pull)) P_ads}; {@code P_ads} =
 * sight line on the view axis, butt at pocket depth; {@code b} = butt now; pivot {@code pv = (1-a) b} (hip: butt,
 * ADS: eye). Not thread-safe (scratch).
 */
public final class WeaponPose {
    /** Shoulder pocket from the eye, view space, m. */
    static final Vector3fc STAND = new Vector3f(0.075F, -0.19F, 0.1F);
    static final Vector3fc PRONE = new Vector3f(0.06F, -0.13F, 0.1F);
    /** Pistol: grip at arm's length. */
    static final Vector3fc PISTOL = new Vector3f(0.11F, -0.2F, -0.38F);
    static final float SPRINT_PITCH_DEG = -28, SPRINT_YAW_DEG = 24;
    /** {@code GameRenderer.getProjectionMatrix} near plane. */
    public static final float NEAR = 0.05F;
    /** Nearest drawn point after the scale >= {@code CLEAR * NEAR}. */
    static final float CLEAR = 2;
    public static final float MAX_SCALE = 8;

    private final Matrix4f t = new Matrix4f();
    private final Vector3f bh = new Vector3f();
    /** Butt of the last {@link #pose}, view space. */
    public final Vector3f butt = new Vector3f();

    public static Vector3fc pocket(Posture p, boolean pistol) {
        return pistol ? PISTOL : p == Posture.PRONE || p == Posture.DOWNED ? PRONE : STAND;
    }

    /** {@code Camera.setRotation}: {@code Ry(pi - yaw) Rx(-pitch) Rz(-roll)}, degrees. */
    public static Quaternionf camera(float yaw, float pitch, float roll, Quaternionf out) {
        return out.rotationYXZ((float) Math.PI - ViewmodelMath.rad(yaw), -ViewmodelMath.rad(pitch),
                -ViewmodelMath.rad(roll));
    }

    /** Gun rotation seen from the camera: {@code C(cam)^-1 C(gun)}. {@code scratch} != {@code out}. */
    public static Quaternionf offset(float camYaw, float camPitch, float camRoll, float yaw, float pitch, float roll,
                                     Quaternionf scratch, Quaternionf out) {
        camera(camYaw, camPitch, camRoll, scratch).conjugate();
        return scratch.mul(camera(yaw, pitch, roll, out), out);
    }

    /**
     * {@code out = T(0, 0, pocketZ - b.z) S(k) aligned}, {@code b} = butt through {@code S(k) aligned}, {@code k} =
     * {@code metresPerUnit} / scale of {@code aligned}: scaled about the eye (sight picture kept), slid along the view
     * axis. {@code buttAds} = butt through {@code out}.
     */
    public static Matrix4f ads(Matrix4fc aligned, float metresPerUnit, Vector3fc buttModel, float pocketZ,
                               Matrix4f out, Vector3f buttAds) {
        float k = metresPerUnit / (float) Math.cbrt(Math.abs(aligned.determinant3x3()));
        out.scaling(k).mul(aligned);
        out.transformPosition(buttModel, buttAds);
        float dz = pocketZ - buttAds.z;
        buttAds.z = pocketZ;
        return out.translateLocal(0, 0, dz);
    }

    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, Vector3fc pocket, float ads, float sprint, float pull,
                         float tiltDeg, Vector3fc sway, Quaternionfc q, Matrix4f out) {
        float h = 1 - ads;
        float dx = h * (pocket.x() - buttAds.x()), dy = h * (pocket.y() - buttAds.y()),
                dz = h * (pocket.z() - buttAds.z()) + pull;
        out.translation(dx, dy, dz).mul(pAds);
        bh.set(buttAds).add(dx, dy, dz);
        float w = sprint * h;
        if (w > 0 || tiltDeg != 0) {
            t.translation(bh).rotateX(-ViewmodelMath.rad(tiltDeg))
                    .rotateY(ViewmodelMath.rad(SPRINT_YAW_DEG * w)).rotateX(ViewmodelMath.rad(SPRINT_PITCH_DEG * w))
                    .translate(-bh.x, -bh.y, -bh.z);
            out.mulLocal(t);
        }
        t.translation(sway).translate(h * bh.x, h * bh.y, h * bh.z).rotate(q).translate(-h * bh.x, -h * bh.y, -h * bh.z);
        out.mulLocal(t);
        t.transformPosition(bh, butt);
        return out;
    }

    /**
     * Uniform scale about the eye (screen image unchanged) putting the nearest drawn point, {@code depth} m in front
     * of the eye ({@code <= 0}: at or behind it), at {@code >= CLEAR * NEAR}; [1, {@link #MAX_SCALE}].
     */
    public static float nearScale(float depth) {
        return Math.min(Math.max(CLEAR * NEAR / Math.max(depth, CLEAR * NEAR / MAX_SCALE), 1), MAX_SCALE);
    }
}
