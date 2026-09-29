package com.wf.mineassault.client.view;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Two-bone arm re-solve (model space): upper joint moved to the body shoulder, hand end kept, elbow toward a pole;
 * upper bone stretched along its own axis when the natural arm is shorter than {@link #BEND} x reach (MW arms are
 * sized for MW's camera). Twist = minimal rotation. Not thread-safe (scratch).
 */
final class ArmIk {
    /** Shoulder joints from the eye, view space, m. */
    static final Vector3fc RIGHT = new Vector3f(0.17F, -0.24F, 0.1F);
    static final Vector3fc LEFT = new Vector3f(-0.17F, -0.24F, 0.1F);
    /** Elbow direction, view space. */
    static final Vector3fc RIGHT_POLE = new Vector3f(0.6F, -1, 0);
    static final Vector3fc LEFT_POLE = new Vector3f(-0.4F, -1, 0);
    /** Upper + lower >= this x shoulder-hand distance (a bent elbow, never locked straight). */
    static final float BEND = 1.03F;

    private final Vector3f pu = new Vector3f();
    private final Vector3f pl = new Vector3f();
    private final Vector3f d1 = new Vector3f();
    private final Vector3f d2 = new Vector3f();
    private final Vector3f dir = new Vector3f();
    private final Vector3f perp = new Vector3f();
    private final Vector3f e = new Vector3f();
    private final Vector3f u = new Vector3f();
    private final Vector3f t = new Vector3f();
    private final Quaternionf q = new Quaternionf();
    private final Matrix3f r = new Matrix3f();
    private final Matrix3f s = new Matrix3f();
    private final Matrix3f qm = new Matrix3f();

    /** {@code upper}, {@code lower}: joint globals, rewritten; {@code hand}: hand joint position; {@code pole}: direction. */
    void solve(Matrix4f upper, Matrix4f lower, Vector3fc hand, Vector3fc shoulder, Vector3fc pole) {
        upper.getTranslation(pu);
        lower.getTranslation(pl);
        pl.sub(pu, d1);
        hand.sub(pl, d2);
        float l1 = d1.length(), l2 = d2.length();
        hand.sub(shoulder, dir);
        float d = dir.length();
        if (l1 < 1e-6F || l2 < 1e-6F || d < 1e-6F) {
            return;
        }
        dir.div(d);
        float l1n = Math.max(l1, BEND * d - l2);
        float a = (l1n * l1n - l2 * l2 + d * d) / (2 * d);
        float h = (float) Math.sqrt(Math.max(l1n * l1n - a * a, 0));
        perp.set(pole).fma(-pole.dot(dir), dir);
        if (perp.lengthSquared() < 1e-12F) {
            perp.set(dir.y, -dir.x, 0);
        }
        perp.normalize();
        e.set(shoulder).fma(a, dir).fma(h, perp);

        upper.get3x3(r);
        r.invert(s).transform(u.set(d1)).normalize();
        stretch(u, l1n / l1, s);
        q.rotationTo(d1.div(l1), t.set(e).sub(shoulder).normalize());
        r.mulLocal(qm.set(q)).mul(s);
        upper.set3x3(r).setTranslation(shoulder);

        lower.get3x3(r);
        q.rotationTo(d2.div(l2), t.set(hand).sub(e).normalize());
        r.mulLocal(qm.set(q));
        lower.set3x3(r).setTranslation(e);
    }

    /** {@code I + (k - 1) u u^T}, {@code u} unit. */
    static Matrix3f stretch(Vector3fc u, float k, Matrix3f out) {
        float c = k - 1;
        return out.set(1 + c * u.x() * u.x(), c * u.x() * u.y(), c * u.x() * u.z(),
                c * u.y() * u.x(), 1 + c * u.y() * u.y(), c * u.y() * u.z(),
                c * u.z() * u.x(), c * u.z() * u.y(), 1 + c * u.z() * u.z());
    }
}
