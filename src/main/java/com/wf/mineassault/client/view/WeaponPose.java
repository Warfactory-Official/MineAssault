package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Weapon pose in camera view space (eye origin, -Z forward, +Y up, metres):
 * {@code T(sway) Q_r T(pv) Q T(-pv) R_tilt@b R_sprint@b T((1-a)(pocket - (0,0,b_ads.z)) + (0,0,pull)) P_ads};
 * {@code Q} = sway + deadzone, {@code Q_r} = recoil lead (about the eye); {@code P_ads} =
 * pack aim view in metres (eye placement = pack's: sight picture kept); {@code b} = butt now; pivot
 * {@code pv = (1-a) b} (hip: butt, ADS: eye). Not thread-safe (scratch).
 */
public final class WeaponPose {
    /**
     * Hip pocket, every posture: sight line point at the butt's depth, from the eye, view space, m. Butt pinned
     * FORBIDDEN: butt drop below the sight line 0.06..0.26 m by gun => sight line from above the eye to far below it.
     * Prone own pocket (0.06, 0.01, 0.1) FORBIDDEN: sight line over the eye => gun across the right half.
     */
    static final Vector3fc STAND = new Vector3f(0.075F, -0.05F, 0.1F);
    /** One-handed (body shorter than {@link #STOCKED_M}): grip at arm's length. */
    static final Vector3fc PISTOL = new Vector3f(0.11F, -0.135F, -0.38F);
    static final float SPRINT_PITCH_DEG = -28, SPRINT_YAW_DEG = 24;
    /** Barrel off the aim above this => no shots (~0.7 px at 1080p FOV 70). */
    public static final float OFF_AIM_DEG = 0.05F;
    /** Wall tilt keeps the muzzle at NDC y >= -{@code VISIBLE} (low ready, gun on screen). */
    static final float VISIBLE = 0.75F;
    static final int TILT_STEPS = 16;
    /** {@code GameRenderer.getProjectionMatrix} near plane. */
    public static final float NEAR = 0.05F;
    /** Nearest drawn point after the scale >= {@code CLEAR * NEAR}. */
    static final float CLEAR = 2;
    public static final float MAX_SCALE = 8;

    private final Matrix4f t = new Matrix4f();
    private final Vector3f bh = new Vector3f();
    /** Butt of the last {@link #pose}, view space. */
    public final Vector3f butt = new Vector3f();

    /** Shortest shouldered body, m: longest handguns ~0.35 (8 in revolver), shortest stocked guns >= 0.45. */
    static final float STOCKED_M = 0.4F;

    /** {@code lengthM} = body length along the line of sight. */
    public static Vector3fc pocket(float lengthM) {
        return lengthM < STOCKED_M ? PISTOL : STAND;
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
     * {@code out = S(k) aligned}, {@code k} = {@code metresPerUnit} / scale of {@code aligned}: scaled about the eye =>
     * sight picture kept. Slide along the view axis FORBIDDEN: rear parts cross the eye, aim points refined at this
     * eye distance leave the post. {@code buttAds} = butt through {@code out}.
     */
    public static Matrix4f ads(Matrix4fc aligned, float metresPerUnit, Vector3fc buttModel, Matrix4f out,
                               Vector3f buttAds) {
        float k = metresPerUnit / (float) Math.cbrt(Math.abs(aligned.determinant3x3()));
        out.scaling(k).mul(aligned);
        out.transformPosition(buttModel, buttAds);
        return out;
    }

    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, Vector3fc pocket, float ads, float sprint, float pull,
                         float tiltDeg, Vector3fc sway, Quaternionfc q, Quaternionfc qRecoil, Matrix4f out) {
        float h = 1 - ads;
        float dx = h * pocket.x(), dy = h * pocket.y(), dz = h * (pocket.z() - buttAds.z()) + pull;
        out.translation(dx, dy, dz).mul(pAds);
        bh.set(buttAds).add(dx, dy, dz);
        float w = sprint * h;
        if (w > 0 || tiltDeg != 0) {
            t.translation(bh).rotateX(-ViewmodelMath.rad(tiltDeg))
                    .rotateY(ViewmodelMath.rad(SPRINT_YAW_DEG * w)).rotateX(ViewmodelMath.rad(SPRINT_PITCH_DEG * w))
                    .translate(-bh.x, -bh.y, -bh.z);
            out.mulLocal(t);
        }
        t.translation(sway).rotate(qRecoil).translate(h * bh.x, h * bh.y, h * bh.z).rotate(q)
                .translate(-h * bh.x, -h * bh.y, -h * bh.z);
        out.mulLocal(t);
        t.transformPosition(bh, butt);
        return out;
    }

    /**
     * Pack near cut, m: {@code NEAR} in {@code aligned} units (pre-row-14 hand pass cut there; MW aim eyes sit inside
     * rear sight housings: blockade AK-12 at 0.041 units, drawn => 85 px over the post).
     */
    public static float adsCut(Matrix4fc aligned, float metresPerUnit) {
        return NEAR * metresPerUnit / (float) Math.cbrt(Math.abs(aligned.determinant3x3()));
    }

    /**
     * Draw scale: near cut {@code NEAR / hipScale} (hip) -> {@code adsCut - pull} (full ADS: pack cut moves with the
     * wall-pulled gun => cuts the same parts), linear in {@code ads}; <= {@link #MAX_SCALE} (Warzone M4 cut 1.3 mm
     * => 38).
     */
    public static float cutScale(float hipScale, float adsCut, float pull, float ads) {
        return Math.min(NEAR / ((1 - ads) * NEAR / hipScale + ads * Math.max(adsCut - pull, 0)), MAX_SCALE);
    }

    /**
     * Recoil lead rotation {@code total aim^-1} (about the eye: distance to the eye kept). About the butt FORBIDDEN:
     * MW per-shot leads (Levka AK-74M 25.7 deg, 3 ticks of auto) swing the receiver through the eye line.
     */
    public static Quaternionf recoil(Quaternionfc total, Quaternionfc aim, Quaternionf out) {
        return total.mul(aim.conjugate(out), out);
    }

    /** Sprint pose rotation off the aim, degrees, upper bound; {@code sprint}, {@code ads} eased. */
    public static float sprintOffAim(float sprint, float ads) {
        return (float) Math.hypot(SPRINT_PITCH_DEG, SPRINT_YAW_DEG) * sprint * (1 - ads);
    }

    /**
     * Largest wall tilt in [0, {@code maxDeg}] leaving {@code muzzle}, turned about {@code butt} as {@link #pose} does
     * (view space), at NDC y >= -{@link #VISIBLE}; {@code tanHalf} = vertical half-FOV tangent. Off screen untilted
     * => 0.
     */
    public static float tiltCap(Vector3fc butt, Vector3fc muzzle, float tanHalf, float maxDeg) {
        float ry = muzzle.y() - butt.y(), rz = muzzle.z() - butt.z(), floor = -VISIBLE * tanHalf;
        if (!visible(butt, ry, rz, 0, floor)) {
            return 0;
        }
        if (visible(butt, ry, rz, maxDeg, floor)) {
            return maxDeg;
        }
        float lo = 0, hi = maxDeg;
        for (int i = 0; i < TILT_STEPS; i++) {
            float mid = (lo + hi) / 2;
            if (visible(butt, ry, rz, mid, floor)) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** {@code rotateX(-deg)}: {@code y' = y cos + z sin}, {@code z' = z cos - y sin}. */
    private static boolean visible(Vector3fc b, float ry, float rz, float deg, float floor) {
        float a = ViewmodelMath.rad(deg), c = (float) Math.cos(a), s = (float) Math.sin(a);
        float y = b.y() + ry * c + rz * s, z = b.z() + rz * c - ry * s;
        return z < 0 && y >= floor * -z;
    }

    /**
     * Hand-pass matrix {@code S(scale) base x}: scale after the view bob's translation in {@code base} => image of
     * {@code base x} kept ({@code base S x} shrinks the bob by {@code 1 / scale}).
     */
    public static Matrix4f drawn(Matrix4fc base, float scale, Matrix4fc x, Matrix4f out) {
        return out.scaling(scale).mul(base).mul(x);
    }

    /**
     * Uniform scale about the eye (screen image unchanged) putting the nearest drawn point, {@code depth} m in front
     * of the eye ({@code <= 0}: at or behind it), at {@code >= CLEAR * NEAR}; [1, {@link #MAX_SCALE}].
     */
    public static float nearScale(float depth) {
        return Math.min(Math.max(CLEAR * NEAR / Math.max(depth, CLEAR * NEAR / MAX_SCALE), 1), MAX_SCALE);
    }
}
