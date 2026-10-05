package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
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
        return x * x * (3 - 2 * x);
    }
}
