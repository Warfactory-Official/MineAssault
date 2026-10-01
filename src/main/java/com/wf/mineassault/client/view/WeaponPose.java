package com.wf.mineassault.client.view;

import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Weapon pose in camera view space (eye origin, -Z forward, +Y up, metres):
 * {@code T(sway) Q_r T(pv) Q T(-pv) R_tilt@b R_sprint@b T(hip + (0,0,pull)) P_ads};
 * {@code Q} = sway + deadzone, {@code Q_r} = recoil lead (about an authored butt, with travel capped); {@code P_ads} =
 * pack aim view in metres (eye placement = pack's: sight picture kept), pushed along the view axis to the eye relief
 * ({@link #push}); {@code pocket} = posture pocket + pack / override hip offset. Hip translation places a stocked
 * sight line at the shoulder pocket, or a handgun grip at the hand pocket. The rifle turns about its butt; a pistol
 * turns about the right shoulder so its grip and attached arms travel together. Both fade to the eye at ADS.
 * Not thread-safe (scratch).
 */
public final class WeaponPose {
    /**
     * Shoulder pocket: sight line point at the butt's depth, from the eye, view space, m. Butt pinned
     * FORBIDDEN: butt drop below the sight line 0.06..0.26 m by gun => sight line from above the eye to far below it.
     * Prone own pocket (0.06, 0.01, 0.1) FORBIDDEN: sight line over the eye => gun across the right half.
     */
    static final Vector3fc STAND = new Vector3f(0.12F, -0.07F, 0.19F);
    /** One-handed (body shorter than {@link #STOCKED_M}): grip at arm's length. */
    static final Vector3fc PISTOL = new Vector3f(0.18F, -0.19F, -0.42F);
    /** Shoulder relative to the held pistol grip, view m. */
    static final Vector3fc PISTOL_SHOULDER = new Vector3f(-0.02F, -0.03F, 0.5F);
    static final float SPRINT_PITCH_DEG = -28, SPRINT_YAW_DEG = 24;
    /** Barrel off the aim above this => no shots (~0.7 px at 1080p FOV 70). */
    public static final float OFF_AIM_DEG = 0.05F;
    /** Wall tilt keeps the muzzle at NDC y >= -{@code VISIBLE} (low ready, gun on screen). */
    static final float VISIBLE = 0.75F;
    static final int TILT_STEPS = 16;
    /**
     * Hand pass projection planes, m: own depth buffer => near 0.5 mm, far past the longest pose (1.9 m + pull). World
     * near 0.05 cut ADS eyes inside rear housings (MW eyes) and hip parts beside the eye.
     */
    public static final float HAND_NEAR = 5e-4F, HAND_FAR = 4;
    /** Cut past a line-of-sight blocker's far face, m. */
    public static final float BLOCK_MARGIN = 1e-3F;
    /** Minimum ADS eye relief behind the nearest geometry on the line of sight, m. */
    public static final float MIN_RELIEF = 0.07F;
    /** Line of sight tube half-width, m: rear aperture rings / notch leaves inside, receiver tops (>= 15 mm) out. */
    public static final float LOS_RADIUS = 0.01F;
    /** ADS push along the view axis bounds, m. */
    public static final float PUSH_MIN = -0.15F, PUSH_MAX = 0.3F;
    /** ADS muzzle depth kept this far inside {@code ServerFire.ORIGIN_REACH}, m. */
    static final float REACH_MARGIN = 0.05F;
    private final Matrix4f t = new Matrix4f();
    private final Vector3f bh = new Vector3f();
    private final Vector3f recoilPivot = new Vector3f();
    private final Vector3f hipPivot = new Vector3f();
    /** Maximum receiver travel added by an anchored recoil pivot, metres. */
    static final float RECOIL_PIVOT_TRAVEL = 0.03F;
    /** Butt of the last {@link #pose}, view space. */
    public final Vector3f butt = new Vector3f();
    /** Right shoulder for a pistol, butt/rear body for a shoulder weapon, after the last pose. */
    public final Vector3f pivot = new Vector3f();

    /** Shortest shouldered body, m: longest handguns ~0.35 (8 in revolver), shortest stocked guns >= 0.45. */
    static final float STOCKED_M = 0.4F;

    /**
     * {@code lengthM} = body length along the line of sight; {@code stocked} = {@code socket_butt} authored; pack
     * {@code hold} wins. Short + stockless (pistols, MP5K, MAC-10) => {@link #PISTOL}, two hands from the clip.
     */
    public static Vector3fc pocket(float lengthM, boolean stocked, @Nullable GunDef.Hold hold) {
        return pistol(lengthM, stocked, hold) ? PISTOL : STAND;
    }

    public static boolean pistol(float lengthM, boolean stocked, @Nullable GunDef.Hold hold) {
        return hold != null ? hold == GunDef.Hold.PISTOL : lengthM < STOCKED_M && !stocked;
    }

    /** Reject a named hand point far outside the pistol body (several legacy sockets are third-person offsets). */
    public static boolean plausibleGrip(Vector3fc grip, Vector3fc muzzle, float bodyLengthM) {
        return grip.distance(muzzle) <= Math.max(0.3F, bodyLengthM * 1.2F);
    }

    /**
     * ADS push along the view axis, m ({@code P_ads' = T(0, 0, -push) P_ads}): {@code relief} null => at least
     * {@link #MIN_RELIEF} behind {@code clearance} (nearest line-of-sight depth in front of the eye, m), at most
     * {@code behind} (line-of-sight geometry behind the eye stays behind it), none for a {@code refined} aim; else
     * exactly {@code relief} behind it; {@code [PUSH_MIN, PUSH_MAX]}, muzzle ({@code muzzleDepth} m before the push)
     * kept inside the server's origin reach.
     */
    public static float push(float clearance, float behind, @Nullable Float relief, float muzzleDepth,
                             boolean refined) {
        float p = relief != null ? relief - clearance
                : refined ? 0 : Math.min(Math.max(0, MIN_RELIEF - clearance), behind);
        p = Math.min(Math.max(p, PUSH_MIN), PUSH_MAX);
        return Math.min(p, (float) ServerFire.ORIGIN_REACH - REACH_MARGIN - muzzleDepth);
    }

    /** Hip offset clamped to {@link GunDef.Pose#HIP_OFFSET_MAX} per axis; true => clamped. */
    public static boolean clampOffset(Vector3fc in, Vector3f out) {
        float m = GunDef.Pose.HIP_OFFSET_MAX;
        out.set(Math.clamp(in.x(), -m, m), Math.clamp(in.y(), -m, m), Math.clamp(in.z(), -m, m));
        return !out.equals(in);
    }

    /** {@link #push} of the pose inputs: {@code pAds} pushed, {@code buttAds} with it. */
    public static void pushAds(Matrix4f pAds, Vector3f buttAds, float push) {
        pAds.translateLocal(0, 0, -push);
        buttAds.z -= push;
    }

    /** Hand pass projection: world FOV + aspect, {@code near} / {@link #HAND_FAR} (image of the world's). */
    public static Matrix4f handProjection(float fovDeg, float aspect, float near, Matrix4f out) {
        return out.setPerspective(ViewmodelMath.rad(fovDeg), aspect, near, HAND_FAR);
    }

    /**
     * Hand near plane: {@link #HAND_NEAR}, at ADS through the line-of-sight blocker ({@code adsCut}, 0 none), moved
     * with the wall pull (cuts the same parts), linear in eased {@code ads}.
     */
    public static float handNear(float adsCut, float pull, float ads) {
        return Math.max(HAND_NEAR, ads * (adsCut - pull));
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
        return pose(pAds, buttAds, pocket, ads, sprint, pull, tiltDeg, sway, q, qRecoil, false, out);
    }

    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, Vector3fc pocket, float ads, float sprint, float pull,
                         float tiltDeg, Vector3fc sway, Quaternionfc q, Quaternionfc qRecoil,
                         boolean anchoredButt, Matrix4f out) {
        return pose(pAds, buttAds, null, pocket, ads, sprint, pull, tiltDeg, sway, q, qRecoil, anchoredButt, out);
    }

    /** {@code gripAds} seats a pistol by its hand contact; null uses the stocked butt/rear-body placement. */
    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, @Nullable Vector3fc gripAds, Vector3fc pocket,
                         float ads, float sprint, float pull, float tiltDeg, Vector3fc sway, Quaternionfc q,
                         Quaternionfc qRecoil, boolean anchoredButt, Matrix4f out) {
        float h = 1 - ads;
        Vector3fc anchor = gripAds == null ? buttAds : gripAds;
        float dx = h * (gripAds == null ? pocket.x() : pocket.x() - anchor.x());
        float dy = h * (gripAds == null ? pocket.y() : pocket.y() - anchor.y());
        float dz = h * (pocket.z() - anchor.z()) + pull;
        out.translation(dx, dy, dz).mul(pAds);
        bh.set(buttAds).add(dx, dy, dz);
        if (gripAds == null) {
            hipPivot.set(bh);
        } else {
            hipPivot.set(pocket).add(PISTOL_SHOULDER);
        }
        float w = sprint * h;
        if (w > 0 || tiltDeg != 0) {
            t.translation(bh).rotateX(-ViewmodelMath.rad(tiltDeg))
                    .rotateY(ViewmodelMath.rad(SPRINT_YAW_DEG * w)).rotateX(ViewmodelMath.rad(SPRINT_PITCH_DEG * w))
                    .translate(-bh.x, -bh.y, -bh.z);
            out.mulLocal(t);
        }
        float travel = 2 * (float) Math.sin(qRecoil.angle() / 2) * bh.length();
        float fraction = anchoredButt && travel > 1e-6F ? Math.min(1, RECOIL_PIVOT_TRAVEL / travel) : 0;
        recoilPivot.set(bh).mul(fraction);
        t.translation(sway).translate(recoilPivot).rotate(qRecoil).translate(-recoilPivot.x, -recoilPivot.y,
                        -recoilPivot.z).translate(h * hipPivot.x, h * hipPivot.y, h * hipPivot.z).rotate(q)
                .translate(-h * hipPivot.x, -h * hipPivot.y, -h * hipPivot.z);
        out.mulLocal(t);
        t.transformPosition(bh, butt);
        t.transformPosition(hipPivot, pivot);
        return out;
    }

    /**
     * Recoil lead rotation {@code total aim^-1}. The pose chooses a capped pivot when a butt anchor exists.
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
}
