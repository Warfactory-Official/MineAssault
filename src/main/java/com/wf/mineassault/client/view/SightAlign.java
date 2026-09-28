package com.wf.mineassault.client.view;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * ADS correction {@code T(-c * ads) slerp(I, q, ads)} applied in view space over the viewmodel {@code vm}. Aim frame
 * (model space; -Z = line of sight, +Y = up) => {@code q} turns it onto the view axis, upright; aim point only =>
 * {@code q = Rz(cant)}. {@code c} = aim origin after {@code q}, xy. Not thread-safe (scratch).
 */
public final class SightAlign {
    private final Matrix4f f = new Matrix4f();
    private final Vector3f p = new Vector3f();
    private final Quaternionf qa = new Quaternionf();
    private final Quaternionf qb = new Quaternionf();
    private final Vector3f ca = new Vector3f();
    private final Vector3f cb = new Vector3f();
    /** Rotation (view space, about the eye) and aim point after it, this solve. */
    public final Quaternionf q = new Quaternionf();
    public final Vector3f c = new Vector3f();

    /**
     * One sight: {@code frame} oriented aim frame or {@code point} (frame null) or neither; {@code cantDeg} used without
     * a frame.
     */
    public SightAlign solve(Matrix4fc vm, @Nullable Matrix4fc frame, @Nullable Vector3f point, float cantDeg) {
        solve(vm, frame, point, cantDeg, q, c);
        return this;
    }

    private void solve(Matrix4fc vm, @Nullable Matrix4fc frame, @Nullable Vector3f point, float cantDeg,
                       Quaternionf qOut, Vector3f cOut) {
        if (frame != null) {
            vm.mul(frame, f).getUnnormalizedRotation(qOut).conjugate();
            f.getTranslation(p);
        } else {
            qOut.rotationZ(ViewmodelMath.rad(cantDeg));
            if (point != null) {
                vm.transformPosition(point, p);
            } else {
                p.zero();
            }
        }
        qOut.transform(p, cOut);
    }

    /**
     * Two sights blended {@code w} (active) / {@code 1 - w} (previous): rotations nlerped, points weighted over those
     * that have one (each after the blended rotation).
     */
    public SightAlign blend(Matrix4fc vm, @Nullable Matrix4fc frameA, @Nullable Vector3f pointA, float cantA,
                            @Nullable Matrix4fc frameB, @Nullable Vector3f pointB, float cantB, float w) {
        if (w >= 1) {
            return solve(vm, frameA, pointA, cantA);
        }
        solve(vm, frameA, pointA, cantA, qa, ca);
        solve(vm, frameB, pointB, cantB, qb, cb);
        qb.nlerp(qa, w, q);
        boolean ha = frameA != null || pointA != null;
        boolean hb = frameB != null || pointB != null;
        c.zero();
        float wa = ha ? w : 0;
        float wb = hb ? 1 - w : 0;
        if (wa + wb > 0) {
            origin(vm, frameA, pointA, ca);
            origin(vm, frameB, pointB, cb);
            c.set(q.transform(ca).mul(wa)).add(q.transform(cb).mul(wb));
        }
        return this;
    }

    private void origin(Matrix4fc vm, @Nullable Matrix4fc frame, @Nullable Vector3f point, Vector3f out) {
        if (frame != null) {
            vm.mul(frame, f).getTranslation(out);
        } else if (point != null) {
            vm.transformPosition(point, out);
        } else {
            out.zero();
        }
    }

    /**
     * Mounted sight aim frame: gun aim frame's axes, origin {@code point}, rolled by {@code cantDeg} (clockwise from
     * behind) => aligned view rolled {@code +cant}, sight upright.
     */
    public static Matrix4f mounted(Matrix4fc gunFrame, Vector3f point, float cantDeg, Matrix4f out) {
        return out.set(gunFrame).setTranslation(point).rotateZ(ViewmodelMath.rad(-cantDeg));
    }

    /** {@code out = T(-c.xy * ads) slerp(I, q, ads) vm}. */
    public Matrix4f apply(Matrix4fc vm, float ads, Matrix4f out) {
        qa.identity().slerp(q, ads);
        return out.translation(-c.x * ads, -c.y * ads, 0).rotate(qa).mul(vm);
    }
}
