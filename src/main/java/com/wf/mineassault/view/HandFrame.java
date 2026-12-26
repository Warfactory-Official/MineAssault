package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunAnimator;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;

/**
 * First-person hand frame decision: sway + kick + offsets -> wall ({@link Wall}) -> {@link WeaponPose} layers ->
 * handling swing / turn lag -> {@link ShoulderSwap}; no rendering types. {@link #decide} writes the drawn gun
 * ({@code view}, model -> view) + pose {@link #x}; zero allocation. Render thread (scratch + sway state).
 */
final class HandFrame {
    /** Resolves wall {@link #pull} / {@link #ready} on the unpulled pose ({@link #pose(float, float, float, Matrix4f)}). */
    interface Wall {
        void resolve(HandFrame h);
    }

    /** m the gun must drop at {@code x} (model -> view) to be off screen at half-FOV tangent {@code tanHalf}. */
    interface LeadDrop {
        float drop(Matrix4f x, float tanHalf);
    }

    /** Per-frame inputs; angles deg, ads / sprint eased. */
    static final class In {
        GunAnimator.Sample sample;
        boolean sprintDriven;
        float now, ads, sprint, shoulder, stanceFactor, kickRoll, kickTilt, handFov, adsCut, drawProgress = Float.NaN;
        boolean bobView, gripSeated, anchored;
        boolean leftArms() {
            return ShoulderSwap.left(shoulder);
        }
        float walk, bob, stressHz;
        float camYaw, camPitch, camRoll, viewYaw, viewPitch, stanceRoll;
        Vector3fc kick, walkShift;
        Vector3fc bore;
        @Nullable
        Vector3fc turnPivot;
        Vector2fc turnLag;
        LeadDrop leadDrop;
        /** {@link PortPresentation} offset, already faded for ADS / sprint, and the posed port (model space); null none. */
        @Nullable
        PortPresentation.Offset present;
        Vector3fc port;
    }

    static final Vector3fc NO_SWAY = new Vector3f();
    static final Quaternionf NO_TURN = new Quaternionf();

    final Vector3f sway = new Vector3f(), swing = new Vector3f(), kick = new Vector3f(), walkShift = new Vector3f();
    final Quaternionf qOff = new Quaternionf(), qAim = new Quaternionf(), qRec = new Quaternionf();
    final WeaponPose pose = new WeaponPose();
    /** {@link WeaponPose#runLift}. */
    float runLift;
    final Matrix4f x = new Matrix4f();
    final Matrix4f baseInverse = new Matrix4f();
    /**
     * Turn the port presentation gave the drawn gun / {@link #armGun}, view space. Arm orientations and poles are taken
     * with it undone: hands go with the gun, wrists and forearms do not wind with it.
     */
    final Quaternionf presented = new Quaternionf(), armTurn = new Quaternionf();
    /** {@link PortPresentation.Offset#freeTwist} of this frame. */
    float freeTwist;
    /** The drawn gun without the port presentation, model -> view: lasers and weapon lights. */
    final Matrix4f aimed = new Matrix4f();
    /** Gun the arms are solved against: {@code view}, or its mirror for left arms. */
    Matrix4f armGun;
    /** Sprint carry share the procedural pose takes; the rest is the sprint clip's. */
    float posedShare = 1;
    /** Wall: pull m, drawn ready weight ({@link WeaponPose#pose}); written by {@link Wall}, kept across frames (eased there). */
    float pull, ready, handNear;

    private final Matrix4f view, base, pAds;
    private final Vector3fc buttAds, hipGripAds, runPivot, pocket;
    private final float[] offset, lead;

    private final Quaternionf qs = new Quaternionf();
    private final WeaponPose restPose = new WeaponPose();
    private final Matrix4f restX = new Matrix4f(), mirrorPlane = new Matrix4f(), swap = new Matrix4f(),
            swapArms = new Matrix4f(), armGunMirror = new Matrix4f(), roll = new Matrix4f(), leadDrop = new Matrix4f(),
            turn = new Matrix4f();
    private final Quaternionf turnQuat = new Quaternionf();
    private final Vector3f pivotView = new Vector3f();
    private float swayAction = 1, swayAt, swayWalk;
    private boolean gripSeated, anchored;
    private float ads;

    /** {@code view}: out, the drawn gun; {@code base}: view pose stack (in); rest: pose inputs of the prepared gun. */
    HandFrame(Matrix4f view, Matrix4f base, Matrix4f pAds, Vector3fc buttAds, Vector3fc hipGripAds, Vector3fc runPivot,
              Vector3fc pocket, float[] offset, float[] lead) {
        this.view = view;
        this.base = base;
        this.pAds = pAds;
        this.buttAds = buttAds;
        this.hipGripAds = hipGripAds;
        this.runPivot = runPivot;
        this.pocket = pocket;
        this.offset = offset;
        this.lead = lead;
    }

    void decide(In in, Wall wall) {
        gripSeated = in.gripSeated;
        anchored = in.anchored;
        ads = in.ads;
        sway(in);
        offsets(in.camYaw, in.camPitch, in.camRoll, in.viewYaw, in.viewPitch, in.stanceRoll, offset, lead, qs, qOff, qAim,
                qRec);
        wall.resolve(this);
        posedShare = in.sprintDriven && in.sample.sprintClip != null ? 1 - Math.min(1, in.sample.sprintWeight) : 1;
        float posedSprint = in.sprint * posedShare;
        float lift = runLift * WeaponPose.lowReady(posedSprint, ready) * (1 - ads);
        sway.add(0, lift, -lift);
        float shoulder = in.shoulder;
        if (shoulder > 0) {
            restPose.pose(pAds, buttAds, grip(), runPivot, pocket, ads, posedSprint, pull, ready, NO_SWAY, NO_TURN,
                    NO_TURN, in.anchored, restX);
            restX.mul(ShoulderSwap.plane(pAds, ads, in.bore, mirrorPlane));
        }
        pose.pose(pAds, buttAds, grip(), runPivot, pocket, ads, posedSprint, pull, ready, sway, qAim, qRec,
                in.anchored, x);
        if (in.kickRoll != 0) {
            WeaponPose.roll(x, pocket, ads, in.kickRoll, roll);
        }
        if (in.kickTilt != 0) {
            WeaponPose.tilt(x, pocket, ads, in.kickTilt, roll);
        }
        float lead = DrawLead.weight(in.drawProgress);
        if (lead > 0) {
            float drop = in.leadDrop.drop(x, (float) Math.tan(ViewmodelMath.rad(in.handFov) / 2));
            x.mulLocal(this.leadDrop.translation(0, -lead * drop, 0));
        }
        handNear = WeaponPose.handNear(in.adsCut, pull, ads);
        view.set(base).mul(x);
        Vector3fc pivot = in.turnPivot;
        if (swing.lengthSquared() > 0 && pivot != null) {
            WeaponPose.swing(view, view.transformPosition(pivot, pivotView), swing.x, swing.z, swing.y, roll);
        }
        if (pivot != null && in.turnLag.lengthSquared() >= 1e-6F) {
            view.transformPosition(pivot, pivotView);
            turnQuat.rotationXYZ(-ViewmodelMath.rad(in.turnLag.y()), -ViewmodelMath.rad(in.turnLag.x()), 0);
            turn.translation(pivotView).rotate(turnQuat).translate(-pivotView.x, -pivotView.y, -pivotView.z);
            view.mulLocal(turn);
        }
        base.invertAffine(baseInverse);
        armGun = view;
        presented.identity();
        armTurn.identity();
        freeTwist = in.present == null ? 0 : in.present.freeTwist();
        PortPresentation.Offset present = in.present;
        if (shoulder > 0 || present != null && !present.none()) {
            swap.set(baseInverse).mul(view);
            if (shoulder > 0) ShoulderSwap.pose(swap, restX, shoulder);
            aimed.set(swap);
            // on the drawn gun the arms hold: never the shot pose x
            if (present != null && !present.none()) {
                present.apply(swap, in.port, 1 - 2 * shoulder);
                present.rotation(1 - 2 * shoulder, presented);
                // a mirrored arm gun carries the turn mirrored back
                present.rotation(in.leftArms() ? 2 * shoulder - 1 : 1 - 2 * shoulder, armTurn);
            }
            view.set(base).mul(swap);
        } else {
            aimed.set(baseInverse).mul(view);
        }
        if (shoulder > 0) {
            ShoulderSwap.pose(x, restX, shoulder);
            if (in.leftArms()) {
                armGun = armGunMirror.set(base).mul(ShoulderSwap.mirror(swapArms.set(swap), mirrorPlane));
            }
        }
    }

    /** The pose under this frame's sway + offsets at the given wall state; {@link #pose}{@code .butt} = its butt. */
    Matrix4f pose(float sprint, float pull, float ready, Matrix4f out) {
        return pose.pose(pAds, buttAds, grip(), runPivot, pocket, ads, sprint, pull, ready, sway, qAim, qRec, anchored,
                out);
    }

    /** Sway of the shot pose: this frame's gait state at {@code walk}. */
    Vector3f shotSway(boolean bobView, float walk, float ads, float sprint, float stanceFactor, Vector3f out) {
        float lift = runLift * WeaponPose.lowReady(sprint, ready) * (1 - ads);
        return ViewBob.sway(walk, ViewBob.amplitude(bobView, swayWalk, ads, swayAction, stanceFactor), sprint, out)
                .add(0, lift, -lift);
    }

    /** [0, 1]: 0 under an action clip, eased. */
    float handsFree() {
        return Math.clamp((swayAction - ViewBob.ACTION_WEIGHT) / (1 - ViewBob.ACTION_WEIGHT), 0, 1);
    }

    @Nullable
    private Vector3fc grip() {
        return gripSeated ? hipGripAds : null;
    }

    private void sway(In in) {
        float dt = Math.clamp(in.now - swayAt, 0, 0.25F);
        swayAction = ViewBob.approach(swayAction, ViewBob.actionTarget(in.sample.action), dt);
        swayWalk = ViewBob.settle(swayWalk, in.bob, dt);
        if (in.stressHz > 0) {
            float stress = in.now * 2 * in.stressHz;
            ViewBob.sway(stress, 1, 1, sway);
            ViewBob.swing(stress, 1, 1, swing);
        } else {
            float amp = ViewBob.amplitude(in.bobView, swayWalk, in.ads, swayAction, in.stanceFactor);
            ViewBob.sway(in.walk, amp, in.sprint, sway);
            ViewBob.swing(in.walk, amp, in.sprint, swing);
        }
        sway.add(kick.set(in.kick)).add(walkShift.set(in.walkShift));
        swayAt = in.now;
    }

    /**
     * Offset rotations seen from the camera ({@link WeaponPose#offset}): {@code total} at view + {@code off},
     * {@code aim} at view + {@code off - lead}, {@code rec} = {@link WeaponPose#recoil}. Deg.
     */
    static void offsets(float camYaw, float camPitch, float camRoll, float yaw, float pitch, float roll, float[] off,
                        float[] lead, Quaternionf scratch, Quaternionf total, Quaternionf aim, Quaternionf rec) {
        WeaponPose.offset(camYaw, camPitch, camRoll, yaw + off[0], pitch + off[1], roll, scratch, total);
        WeaponPose.offset(camYaw, camPitch, camRoll, yaw + off[0] - lead[0], pitch + off[1] - lead[1], roll, scratch,
                aim);
        WeaponPose.recoil(total, aim, rec);
    }
}
