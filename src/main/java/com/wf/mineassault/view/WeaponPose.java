package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;

/**
 * Weapon pose in camera view space (eye origin, -Z forward, +Y up, metres):
 * {@code T(sway) Q_r T(pv) Q T(-pv) {@link #carry} T(hip + (0,0,pull)) P_ads};
 * {@code Q} = sway + deadzone, {@code Q_r} = recoil lead (about an authored butt, travel capped, fading to the eye at
 * ADS: view lock => sight picture kept; handgun: about the wrist); {@code P_ads} =
 * aligned sight frame in metres; {@code pocket} = posture pocket + pack / override hip offset. Hip translation places a stocked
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
    /** {@link GunDef.Hold#HIP}: right grip at the hanging right hand, waist height. */
    static final Vector3fc HIP = new Vector3f(0.25F, -0.2F, -0.2F);
    /**
     * Pistol ADS: grip at least this far ahead of the eye, view m (pack eyes sit at the rear sight: grip ~0.2 m, arms
     * folded at the face). Slid along the view axis => sight picture kept. Right shoulder (0.29, -0.33, 0), reach
     * 0.59: grip 0.08 under the line => 0.95 reach.
     */
    static final float PISTOL_ADS_GRIP_DEPTH = 0.4F;
    /** Shoulder relative to the held pistol grip, view m. */
    static final Vector3fc PISTOL_SHOULDER = new Vector3f(-0.02F, -0.03F, 0.5F);
    /**
     * Sprint carry, low ready (user 2026-12-23): gun turned about {@link #carryPivot} ({@code Ry Rx Rz}, deg), then
     * shifted (view m). Pitch below ~-16 without a lift: long guns off screen at FOV 80.
     */
    record Carry(float pitchDeg, float yawDeg, float rollDeg, Vector3fc shift) { }

    static final Carry RIFLE_RUN = new Carry(-10.5F, 32, 21, new Vector3f(-0.055F, 0.045F, -0.01F));
    static final Carry PISTOL_RUN = new Carry(-10.5F, 24, 21, new Vector3f(-0.0275F, 0.045F, -0.003F));
    /** Pistol at a wall: high ready, muzzle up, hands drawn to the chest (user 2026-12-23). */
    static final Carry PISTOL_READY = new Carry(50, 8, -6, new Vector3f(-0.07F, 0.02F, -0.06F));
    /** Carry channels against the eased sprint weight, exponents: muzzle drops first, roll trails. */
    private static final float PITCH_LEAD = 0.8F, ROLL_LAG = 1.35F;
    /** Carry pivot, right elbow -> wrist share. */
    private static final float PIVOT_REACH = 0.55F;
    /** Carry pivot without a right grip: a rifle's {@link #carryPivot}. */
    static final Vector3fc RUN_PIVOT = new Vector3f(0.14F, -0.31F, 0);
    /** FOV setting the hip pose is drawn at, degrees. */
    static final float HIP_FOV = 70;
    /** Barrel off the aim above this => no shots (~0.7 px at 1080p FOV 70). */
    public static final float OFF_AIM_DEG = 0.05F;
    /**
     * Sprint carry lift: muzzle at NDC y >= -{@code RUN_VISIBLE} (clear of the hotbar: thin muzzles, AUG) at the lowest
     * step ({@code RUN_DIP} m, measured: vanilla sprint bob + gait), up to {@code RUN_LIFT_MAX} m, as far ahead as up
     * (bullpups, stubby SMGs). Up alone FORBIDDEN: P90 fills the view.
     */
    static final float RUN_VISIBLE = 0.7F, RUN_DIP = 0.105F, RUN_LIFT_MAX = 0.1F;
    /**
     * Hand pass projection planes, m: own depth buffer => near 0.5 mm, far past the longest pose (1.9 m + pull). World
     * near 0.05 cut ADS eyes inside rear housings (MW eyes) and hip parts beside the eye.
     */
    public static final float HAND_NEAR = 5e-4F, HAND_FAR = 4;
    /** Cut past a line-of-sight blocker's far face, m. */
    public static final float BLOCK_MARGIN = 1e-3F;
    /** Line of sight tube half-width, m: rear aperture rings / notch leaves inside, receiver tops (>= 15 mm) out. */
    public static final float LOS_RADIUS = 0.01F;
    private final Matrix4f t = new Matrix4f();
    private final Vector3f bh = new Vector3f();
    private final Vector3f recoilPivot = new Vector3f();
    private final Vector3f hipPivot = new Vector3f();
    /** Handgun recoil pivot relative to the grip, view m: wrist below and behind the hand. */
    static final Vector3fc WRIST = new Vector3f(0, -0.03F, 0.07F);
    /** Maximum receiver travel added by an anchored recoil pivot, metres. */
    static final float RECOIL_PIVOT_TRAVEL = 0.03F;
    /** Butt of the last {@link #pose}, view space. */
    public final Vector3f butt = new Vector3f();
    /** Right shoulder for a pistol, butt/rear body for a shoulder weapon, after the last pose. */
    public final Vector3f pivot = new Vector3f();
    private final Matrix4f carry = new Matrix4f();

    /** Shortest shouldered body, m: longest handguns ~0.35 (8 in revolver), shortest stocked guns >= 0.45. */
    static final float STOCKED_M = 0.4F;

    /**
     * {@code lengthM} = body length along the line of sight; {@code stocked} = BUTT authored; pack
     * {@code hold} wins. Short + stockless (pistols, MP5K, MAC-10) => {@link #PISTOL}, two hands from the clip.
     */
    public static Vector3fc pocket(float lengthM, boolean stocked, @Nullable GunDef.Hold hold) {
        return hold == GunDef.Hold.HIP ? HIP : pistol(lengthM, stocked, hold) ? PISTOL : STAND;
    }

    /** Hip pose seated by the right grip ({@code gripAds} of {@link #pose}), not the butt. */
    public static boolean gripSeated(float lengthM, boolean stocked, @Nullable GunDef.Hold hold) {
        return hold == GunDef.Hold.HIP || pistol(lengthM, stocked, hold);
    }

    public static boolean pistol(float lengthM, boolean stocked, @Nullable GunDef.Hold hold) {
        return hold != null ? hold == GunDef.Hold.PISTOL : lengthM < STOCKED_M && !stocked;
    }

    /** Hip offset clamped to {@link GunDef.Pose#HIP_OFFSET_MAX} per axis; true => clamped. */
    public static boolean clampOffset(Vector3fc in, Vector3f out) {
        float m = GunDef.Pose.HIP_OFFSET_MAX;
        out.set(Math.clamp(in.x(), -m, m), Math.clamp(in.y(), -m, m), Math.clamp(in.z(), -m, m));
        return !out.equals(in);
    }

    /**
     * FOV the gun is drawn at, degrees: at the hip as if the FOV setting were {@link #HIP_FOV} (vanilla's fixed hand FOV,
     * what holds are authored at), at eased {@code ads} 1 the world's (sights and scopes line up with the world).
     */
    static float handFov(float worldFov, float settingFov, float ads) {
        return worldFov * (HIP_FOV / settingFov + (1 - HIP_FOV / settingFov) * ads);
    }

    /**
     * Depth factor putting a point of the drawn gun into the world where it is seen: same pixel and size on screen, same
     * offset from the view axis.
     */
    static float worldDepth(float handFov, float worldFov) {
        return (float) (Math.tan(ViewmodelMath.rad(handFov) / 2) / Math.tan(ViewmodelMath.rad(worldFov) / 2));
    }

    /** Hand pass projection: {@link #handFov} + window aspect, {@code near} / {@link #HAND_FAR}. */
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
     * sight picture kept. Slide toward the eye FORBIDDEN: rear parts cross the eye, aim points refined at this eye
     * distance leave the post; pistols slid away ({@link #PISTOL_ADS_GRIP_DEPTH}). {@code buttAds} = butt through
     * {@code out}.
     */
    public static Matrix4f ads(Matrix4fc aligned, float metresPerUnit, Vector3fc buttModel, Matrix4f out,
                               Vector3f buttAds) {
        float k = metresPerUnit / (float) Math.cbrt(Math.abs(aligned.determinant3x3()));
        out.scaling(k).mul(aligned);
        out.transformPosition(buttModel, buttAds);
        return out;
    }

    /**
     * Pistol: {@code gripModel} through {@code pAds} -> {@code hipGripAds}; grip deeper than {@link #PISTOL_ADS_GRIP_DEPTH}
     * => {@code pAds}, {@code hipGripAds}, {@code buttAds} slid back by the excess. Returns {@code adsCut} moved with
     * them (0 stays 0).
     */
    static float seatGrip(Matrix4f pAds, Vector3fc gripModel, Vector3f hipGripAds, Vector3f buttAds, float adsCut) {
        pAds.transformPosition(gripModel, hipGripAds);
        float push = PISTOL_ADS_GRIP_DEPTH + hipGripAds.z;
        if (push <= 0) {
            return adsCut;
        }
        pAds.translateLocal(0, 0, -push);
        hipGripAds.z -= push;
        buttAds.z -= push;
        return adsCut > 0 ? adsCut + push : 0;
    }

    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, Vector3fc pocket, float ads, float sprint, float pull,
                         float ready, Vector3fc sway, Quaternionfc q, Quaternionfc qRecoil, Matrix4f out) {
        return pose(pAds, buttAds, pocket, ads, sprint, pull, ready, sway, q, qRecoil, false, out);
    }

    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, Vector3fc pocket, float ads, float sprint, float pull,
                         float ready, Vector3fc sway, Quaternionfc q, Quaternionfc qRecoil,
                         boolean anchoredButt, Matrix4f out) {
        return pose(pAds, buttAds, null, RUN_PIVOT, pocket, ads, sprint, pull, ready, sway, q, qRecoil, anchoredButt,
                out);
    }

    /**
     * {@code gripAds} seats a pistol by its hand contact; null uses the stocked butt/rear-body placement.
     * {@code carryPivot}: carry pivot, view space ({@link #RUN_PIVOT} without a right grip). {@code ready}: wall ready
     * weight [-1, 1], + = low ready (the sprint carry), - = {@link #PISTOL_READY}; kept in ADS.
     */
    public Matrix4f pose(Matrix4fc pAds, Vector3fc buttAds, @Nullable Vector3fc gripAds, Vector3fc carryPivot,
                         Vector3fc pocket,
                         float ads, float sprint, float pull, float ready, Vector3fc sway, Quaternionfc q,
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
        Carry run = gripAds == null ? RIFLE_RUN : PISTOL_RUN;
        carry(run, carryPivot, lowReady(sprint * h, ready), carry);
        if (ready < 0) {
            carry.mulLocal(carry(PISTOL_READY, carryPivot, -ready, t));
        }
        out.mulLocal(carry);
        float travel = 2 * (float) Math.sin(qRecoil.angle() / 2) * bh.length();
        float fraction = anchoredButt && travel > 1e-6F ? Math.min(1, RECOIL_PIVOT_TRAVEL / travel) : 0;
        if (gripAds != null) {
            recoilPivot.set(gripAds).add(dx, dy, dz).add(WRIST);
        } else {
            recoilPivot.set(bh).mul(fraction * h);
        }
        t.translation(sway).translate(recoilPivot).rotate(qRecoil).translate(-recoilPivot.x, -recoilPivot.y,
                        -recoilPivot.z).translate(h * hipPivot.x, h * hipPivot.y, h * hipPivot.z).rotate(q)
                .translate(-h * hipPivot.x, -h * hipPivot.y, -h * hipPivot.z);
        out.mulLocal(t);
        t.transformPosition(bh, butt);
        t.transformPosition(hipPivot, pivot);
        return out;
    }

    /**
     * {@code x} turned {@code deg} clockwise (shooter's view) about the view-parallel axis through the sight line: eye at
     * ADS, {@code pocket} at hip, lerped by {@code ads}. Axis parallel to the bore => aim kept.
     */
    public static Matrix4f roll(Matrix4f x, Vector3fc pocket, float ads, float deg, Matrix4f scratch) {
        float h = 1 - ads;
        return x.mulLocal(scratch.translation(h * pocket.x(), h * pocket.y(), 0).rotateZ(-ViewmodelMath.rad(deg))
                .translate(-h * pocket.x(), -h * pocket.y(), 0));
    }

    /** {@code x} turned {@code deg} muzzle up about the view X axis through {@link #roll}'s pivot. */
    public static Matrix4f tilt(Matrix4f x, Vector3fc pocket, float ads, float deg, Matrix4f scratch) {
        float h = 1 - ads;
        return x.mulLocal(scratch.translation(h * pocket.x(), h * pocket.y(), h * pocket.z())
                .rotateX(ViewmodelMath.rad(deg)).translate(-h * pocket.x(), -h * pocket.y(), -h * pocket.z()));
    }

    /**
     * {@code x} turned about {@code pivot}: {@code yawDeg} muzzle left, {@code pitchDeg} muzzle up, {@code rollDeg}
     * clockwise (shooter's view).
     */
    public static Matrix4f swing(Matrix4f x, Vector3fc pivot, float yawDeg, float pitchDeg, float rollDeg,
                                 Matrix4f scratch) {
        return x.mulLocal(scratch.translation(pivot).rotateY(ViewmodelMath.rad(yawDeg)).rotateX(ViewmodelMath.rad(pitchDeg))
                .rotateZ(-ViewmodelMath.rad(rollDeg)).translate(-pivot.x(), -pivot.y(), -pivot.z()));
    }

    /**
     * Recoil lead rotation {@code total aim^-1}. The pose chooses a capped pivot when a butt anchor exists.
     */
    public static Quaternionf recoil(Quaternionfc total, Quaternionfc aim, Quaternionf out) {
        return total.mul(aim.conjugate(out), out);
    }

    /** {@code c} at weight {@code w}: {@code T(shift w) T(pv) Ry Rx Rz T(-pv)}. */
    static Matrix4f carry(Carry c, Vector3fc pv, float w, Matrix4f out) {
        if (w <= 0) return out.identity();
        Vector3fc d = c.shift();
        return out.translation(d.x() * w + pv.x(), d.y() * w + pv.y(), d.z() * w + pv.z())
                .rotateY(ViewmodelMath.rad(c.yawDeg() * w))
                .rotateX(ViewmodelMath.rad(c.pitchDeg() * (float) Math.pow(w, PITCH_LEAD)))
                .rotateZ(ViewmodelMath.rad(c.rollDeg() * (float) Math.pow(w, ROLL_LAG)))
                .translate(-pv.x(), -pv.y(), -pv.z());
    }

    /** {@code elbow} (hip pose) -> sprint carry pivot. */
    static Vector3f carryPivot(Vector3f elbow, Vector3fc wrist) {
        return elbow.lerp(wrist, PIVOT_REACH);
    }

    /** Low ready weight of {@code sprint} and the signed wall {@code ready}. */
    static float lowReady(float sprint, float ready) {
        return ready < 0 ? sprint * (1 + ready) : ready + sprint - ready * sprint;
    }

    /** View +y and -z, m, for {@code muzzle} (full sprint carry, view space). */
    static float runLift(Vector3fc muzzle, float tanHalf) {
        float slope = RUN_VISIBLE * tanHalf;
        return Math.clamp((slope * muzzle.z() - muzzle.y() + RUN_DIP) / (1 + slope), 0, RUN_LIFT_MAX);
    }

    /** Carry rotation off the aim, degrees, lower bound over all carries; {@code sprint}, {@code ads} eased. */
    public static float carryOffAim(float sprint, float ads) {
        return Math.min(Math.abs(RIFLE_RUN.pitchDeg()), Math.abs(PISTOL_RUN.pitchDeg())) * sprint * (1 - ads);
    }
}
