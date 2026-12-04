package com.wf.mineassault.view;

import com.wf.mineassault.aim.Smoothed;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

/** View-space math shared by the first-person renderers. */
public final class ViewmodelMath {
    private ViewmodelMath() {
    }

    /**
     * Window px of the vanishing point of view-space direction {@code d} (camera rotation undone) through level
     * projection {@code proj}; false => behind the camera.
     */
    public static boolean vanish(Matrix4fc proj, Vector3fc d, int w, int h, float[] out) {
        Vector4f p = proj.transform(new Vector4f(d, 0));
        if (p.w <= 1e-6F) {
            return false;
        }
        out[0] = (p.x / p.w + 1) / 2 * w;
        out[1] = (1 - p.y / p.w) / 2 * h;
        return true;
    }

    public static float rad(float deg) {
        return deg * ((float) Math.PI / 180F);
    }

    /** Smoothstep. */
    public static float ease(float x) {
        return Smoothed.ease(x);
    }

    /**
     * Turn of {@code leaf} (hinge = origin, axis = X) about its X putting notch {@code a0} on {@code frame}'s line
     * (-z), both projected along the axis: exact line / notch circle intersection nearest the rest; line clear of the
     * circle => closest approach. Rad; render thread (shared scratch).
     */
    public static float leafAngle(Matrix4fc leaf, Vector3fc a0, Matrix4fc frame) {
        Vector3f axis = leaf.transformDirection(LEAF_AXIS.set(1, 0, 0)).normalize();
        Vector3f hinge = leaf.getTranslation(LEAF_HINGE);
        Vector3f r0 = LEAF_R.set(a0).sub(hinge);
        r0.fma(-r0.dot(axis), axis);
        Vector3f p = frame.getTranslation(LEAF_P).sub(hinge);
        p.fma(-p.dot(axis), axis);
        Vector3f f = frame.transformDirection(LEAF_F.set(0, 0, -1));
        f.fma(-f.dot(axis), axis);
        float a = f.lengthSquared(), b = p.dot(f), c = p.lengthSquared() - r0.lengthSquared();
        float root = (float) Math.sqrt(Math.max(b * b - a * c, 0));
        float best = Float.NaN;
        for (int k = -1; k <= 1; k += 2) {
            Vector3f v = LEAF_V.set(p).fma((-b + k * root) / a, f);
            float turn = (float) Math.atan2(r0.cross(v, LEAF_C).dot(axis), r0.dot(v));
            if (!(Math.abs(turn) >= Math.abs(best))) {
                best = turn;
            }
        }
        return best;
    }

    private static final Vector3f LEAF_AXIS = new Vector3f(), LEAF_HINGE = new Vector3f(), LEAF_R = new Vector3f(),
            LEAF_P = new Vector3f(), LEAF_F = new Vector3f(), LEAF_V = new Vector3f(), LEAF_C = new Vector3f();
}
