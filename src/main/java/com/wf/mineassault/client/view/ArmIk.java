package com.wf.mineassault.client.view;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Two-bone solver for the third-person skin-mapped arm adapter; first person: {@link com.wf.wflib.client.view.ArmViewPose}. Not thread-safe
 * (scratch).
 */
final class ArmIk {
    /** Shoulder joints from the eye, view space, m. */
    static final Vector3fc RIGHT = new Vector3f(0.17F, -0.24F, 0.1F);
    static final Vector3fc LEFT = new Vector3f(-0.17F, -0.24F, 0.1F);
    /** Elbow direction, view space. */
    static final Vector3fc RIGHT_POLE = new Vector3f(0.6F, -1, 0);
    static final Vector3fc LEFT_POLE = new Vector3f(-0.4F, -1, 0);
    private static final float REACH_EPSILON = 1e-4F;
    private static final float MAX_REACH_FRACTION = 0.97F;
    /** Forearm twist toward a grip frame, at most (rad). */
    static final float MAX_TWIST = (float) Math.toRadians(100.0);

    private final Vector3f pu = new Vector3f();
    private final Vector3f pl = new Vector3f();
    private final Vector3f d1 = new Vector3f();
    private final Vector3f d2 = new Vector3f();
    private final Vector3f dir = new Vector3f();
    private final Vector3f perp = new Vector3f();
    private final Vector3f e = new Vector3f();
    private final Vector3f solvedHand = new Vector3f();
    private final Vector3f t = new Vector3f();
    private final Vector3f axis = new Vector3f();
    private final Vector3f side = new Vector3f();
    private final Vector3f want = new Vector3f();
    private final Quaternionf q = new Quaternionf();
    private final Matrix3f r = new Matrix3f();
    private final Matrix3f qm = new Matrix3f();

    /** {@code upper}, {@code lower}: joint globals, rewritten; returns the reachable wrist target. */
    Vector3f solve(Matrix4f upper, Matrix4f lower, Vector3fc hand, Vector3fc shoulder, Vector3fc pole) {
        return solve(upper, lower, hand, hand, shoulder, pole);
    }

    /** Rest-hand fixes segment lengths; target-hand is the animated contact goal. */
    Vector3f solve(Matrix4f upper, Matrix4f lower, Vector3fc restHand, Vector3fc targetHand,
                   Vector3fc shoulder, Vector3fc pole) {
        upper.getTranslation(pu);
        lower.getTranslation(pl);
        pl.sub(pu, d1);
        restHand.sub(pl, d2);
        float l1 = d1.length(), l2 = d2.length();
        targetHand.sub(shoulder, dir);
        float d = dir.length();
        if (l1 < 1e-6F || l2 < 1e-6F || d < 1e-6F) {
            return solvedHand.set(targetHand);
        }
        dir.div(d);
        float minimumReach = Math.abs(l1 - l2) + REACH_EPSILON;
        float maximumReach = Math.max(minimumReach, (l1 + l2) * MAX_REACH_FRACTION);
        d = Math.clamp(d, minimumReach, maximumReach);
        solvedHand.set(shoulder).fma(d, dir);
        float a = (l1 * l1 - l2 * l2 + d * d) / (2 * d);
        float h = (float) Math.sqrt(Math.max(l1 * l1 - a * a, 0));
        perp.set(pole).fma(-pole.dot(dir), dir);
        if (perp.lengthSquared() < 1e-12F) {
            perp.set(dir.y, -dir.x, 0);
        }
        perp.normalize();
        e.set(shoulder).fma(a, dir).fma(h, perp);

        upper.get3x3(r);
        q.rotationTo(d1.div(l1), t.set(e).sub(shoulder).normalize());
        r.mulLocal(qm.set(q));
        upper.set3x3(r).setTranslation(shoulder);

        // Forearm inherits the upper bone's swing (twist continuous across the elbow), then bends minimally.
        lower.get3x3(r);
        r.mulLocal(qm);
        q.transform(d2.div(l2));
        q.rotationTo(d2, t.set(solvedHand).sub(e).normalize());
        r.mulLocal(qm.set(q));
        lower.set3x3(r).setTranslation(e);
        return solvedHand;
    }

    /**
     * Twists {@code lower} about its own +Y (forearm -> fist) {@code weight} of the way to its +Z meeting {@code gripZ}
     * (hand frame +Z, same space) projected off the forearm; at most {@link #MAX_TWIST}. Returns the applied angle.
     */
    float twist(Matrix4f lower, Vector3fc gripZ, float weight) {
        lower.getColumn(1, axis).normalize();
        lower.getColumn(2, side);
        side.fma(-side.dot(axis), axis);
        want.set(gripZ).fma(-gripZ.dot(axis), axis);
        if (side.lengthSquared() < 1e-12F || want.lengthSquared() < 1e-12F) {
            return 0;
        }
        side.normalize();
        want.normalize();
        float angle = (float) Math.atan2(axis.dot(side.cross(want, t)), side.dot(want));
        angle = Math.clamp(angle, -MAX_TWIST, MAX_TWIST) * weight;
        lower.get3x3(r);
        r.rotateLocal(angle, axis.x, axis.y, axis.z);
        lower.set3x3(r);
        return angle;
    }
}
