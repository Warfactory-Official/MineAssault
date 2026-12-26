package com.wf.mineassault.view;

import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** View-space side of {@link MagPacking}, m: where the magazine is held, and the working fist put onto the round. */
final class PackingPose {
    /** Right-handed player: mouth centre held / worked on; bullets; out of the mouth. */
    private static final Vector3fc HELD = new Vector3f(-0.06F, -0.14F, -0.40F), WORK = new Vector3f(-0.04F, -0.10F, -0.37F),
            NOSE = new Vector3f(-0.97F, 0, -0.25F), UP = new Vector3f(-0.05F, 0.92F, 0.38F);
    /** Belt: bullets ahead, lead to the working hand's side. */
    private static final Vector3fc BELT = new Vector3f(0.08F, -0.08F, 0), BELT_NOSE = new Vector3f(-0.64F, 0, -0.77F),
            BELT_UP = new Vector3f(0, 0.85F, 0.52F);
    /** Pan: level, over the forearm. */
    private static final Vector3fc PAN_UP = new Vector3f(-0.05F, 0.99F, 0.06F);
    static final Vector3fc PARK = new Vector3f(0.30F, -0.62F, -0.10F);
    /** Held point from the fist's axis (toward the magazine, up) and back from its end, m; roll over the mouth, rad. */
    private static final float SIDE = 0.039F, TOP = 0.039F, BACK = 0.020F, BACK_SHARE = 0.05F, ROLL = 0.45F;
    /** Belt: round lies along the forearm => near its axis. */
    private static final float BELT_TOP = 0.012F, BELT_BACK = 0.012F;
    private static final int FIT = 4;
    private static final PackingSway STILL = new PackingSway();
    /** Off-hand fist under the mouth, m: share of the body, bounds; drawn half width; how deep the body sits in it. */
    private static final float HOLD = 0.6F, HOLD_MIN = 0.085F, HOLD_MAX = 0.13F, FIST_HALF = 0.042F, SUNK = 0.010F,
            FIST_CORNER = 0.055F;

    /** Mouth frame -> view. */
    final Matrix4f mouth = new Matrix4f();
    private final Vector3f at = new Vector3f(), x = new Vector3f(), y = new Vector3f(), z = new Vector3f(), along = new Vector3f(),
            palm = new Vector3f(), thumb = new Vector3f(), elbow = new Vector3f(), pole = new Vector3f();
    private final Matrix4f upper = new Matrix4f(), lower = new Matrix4f(), still = new Matrix4f();
    private final Quaternionf hand = new Quaternionf();
    private PackingSway sway;

    void mouth(boolean belt, boolean pan, boolean mirrored, float work, float lift, PackingSway sway) {
        this.sway = sway;
        at.set(HELD).lerp(WORK, work).add(0, lift, 0);
        if (belt) at.add(BELT);
        z.set(belt ? BELT_NOSE : NOSE).normalize().negate();
        y.set(belt ? BELT_UP : pan ? PAN_UP : UP).fma(-z.dot(y), z).normalize();
        if (mirrored) {
            at.x = -at.x;
            z.x = -z.x;
            y.x = -y.x;
        }
        x.set(y).cross(z);
        mouth.set(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, at.x, at.y, at.z, 1);
    }

    /** {@link #support} at rest, then the arm swayed and {@link #mouth} carried by its forearm: no slip in the fist. */
    void hold(float x, float depth, boolean belt, boolean pan, boolean mirrored, PlayerArms.Lengths lengths, Vector3f shoulder, Vector3f wrist) {
        PackingSway moving = sway;
        sway = STILL;
        support(x, depth, belt, pan, mirrored, lengths, shoulder, wrist);
        ArmViewPose.solve(wrist, null, shoulder, pole(!mirrored, mirrored), lengths, upper, still, elbow);
        sway = moving;
        wrist.add(mouth.transformDirection(palm.set(moving.give).mul(mirrored ? -1 : 1, 1, 1)));
        shoulder(!mirrored, mirrored, shoulder);
        ArmViewPose.solve(wrist, null, shoulder, pole(!mirrored, mirrored), lengths, upper, lower, elbow);
        mouth.mulLocal(still.invertAffine()).mulLocal(lower).getTranslation(at);
    }

    /** Fist end {@code wrist} with {@code packing}'s round in it; returns the hand frame. {@code shoulder}: unmoved joint. */
    Quaternionf fit(MagPacking packing, boolean mirrored, PlayerArms.Lengths lengths, Vector3f shoulder, Vector3f wrist) {
        shoulder(mirrored, mirrored, shoulder);
        along.set(at).sub(shoulder).normalize();
        // fist lies along the forearm, which the wrist goal itself turns
        for (int k = 0; k < FIT; k++) {
            fist(packing, mirrored, wrist);
            ArmViewPose.solve(wrist, hand, shoulder, pole(mirrored, mirrored), lengths, upper,
                    lower, elbow);
            lower.getColumn(1, along).normalize();
            shoulder(mirrored, mirrored, shoulder);
        }
        fist(packing, mirrored, wrist);
        return hand;
    }

    /** Off-hand fist end round a body {@code depth} m deep; shallower than the fist's place => up against its bottom. */
    private void support(float x, float depth, boolean belt, boolean pan, boolean mirrored, PlayerArms.Lengths lengths, Vector3f shoulder, Vector3f wrist) {
        float down = pan ? depth + FIST_CORNER : mirrored && belt ? depth : Math.clamp(depth * HOLD, HOLD_MIN, HOLD_MAX);
        for (int k = 0; ; k++) {
            mouth.transformPosition(wrist.set(x, -down, 0));
            shoulder(!mirrored, mirrored, shoulder);
            if (pan || depth >= down || k == FIT) return;
            ArmViewPose.solve(wrist, null, shoulder, pole(!mirrored, mirrored), lengths, upper,
                    lower, elbow);
            shoulder(!mirrored, mirrored, shoulder);
            lower.getColumn(1, along).normalize();
            mouth.transformPosition(palm.set(x, -depth, 0)).sub(wrist);
            float ahead = palm.dot(along), off = palm.fma(-ahead, along).length();
            float gap = (float) Math.hypot(Math.max(ahead, 0), Math.max(off - FIST_HALF, 0)) + SUNK;
            if (gap <= SUNK) return;
            down -= gap;
        }
    }

    void shoulder(boolean left, boolean mirrored, Vector3f out) {
        ArmViewPose.shoulder(left, out);
        Vector3f d = sway.shoulder[left == mirrored ? 0 : 1];
        out.add(mirrored ? -d.x : d.x, d.y, d.z);
    }

    Vector3f pole(boolean left, boolean mirrored) {
        Vector3f d = sway.pole[left == mirrored ? 0 : 1];
        return pole.set(left ? ArmViewPose.LEFT_POLE : ArmViewPose.RIGHT_POLE).add(mirrored ? -d.x : d.x, d.y, d.z);
    }

    private void fist(MagPacking packing, boolean mirrored, Vector3f wrist) {
        float s = mirrored ? -1 : 1;
        boolean belt = packing instanceof BeltPacking;
        float roll = ROLL + sway.roll;
        palm.set(-s * (float) Math.cos(roll), -(float) Math.sin(roll), 0);
        palm.fma(-palm.dot(along), along).normalize();
        thumb.set(palm).cross(along).mul(-s);
        mouth.transformPosition(wrist.set(packing.hand)).fma(belt ? BELT_BACK : Math.min(BACK, BACK_SHARE * packing.length), along).fma(belt ? 0 : -SIDE, palm)
                .fma(belt ? -BELT_TOP : -TOP, thumb);
        ArmViewPose.handFrame(along, palm.mul(s), hand);
    }
}
