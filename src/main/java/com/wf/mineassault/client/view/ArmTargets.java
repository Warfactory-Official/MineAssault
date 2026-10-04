package com.wf.mineassault.client.view;

import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Resolves player-owned hand goals; gun motion supplies geometry, never arm authority. */
final class ArmTargets {
    /** View-space wrist rests, metres from the eye. Used when an optional grip is absent. */
    static final Vector3fc RIGHT_REST = new Vector3f(0.18F, -0.20F, 0.12F);
    static final Vector3fc LEFT_REST = new Vector3f(-0.30F, -0.36F, 0.16F);

    private ArmTargets() { }

    /** Hand target priority: authored animation target, gun contact anchor, then viewmodel rest. */
    static Vector3f resolve(boolean explicitOverride, int animatedTarget, int grip, Matrix4f[] gunPalette,
                            Matrix4f[] referencePalette, Matrix4fc modelToView, Matrix4fc viewToModel,
                            boolean left, Vector3f out, Matrix4f baseView, Matrix4f targetView) {
        if (explicitOverride && animatedTarget >= 0 && animatedTarget < gunPalette.length) {
            if (grip >= 0 && grip < referencePalette.length) {
                baseView.set(modelToView).mul(referencePalette[grip]);
            } else {
                baseView.identity().translation(left ? LEFT_REST : RIGHT_REST);
            }
            targetView.set(gunPalette[animatedTarget]).mul(baseView);
            return viewToModel.transformPosition(targetView.getTranslation(out), out);
        }
        if (grip >= 0 && grip < gunPalette.length) {
            return gunPalette[grip].getTranslation(out);
        }
        return viewToModel.transformPosition(left ? LEFT_REST : RIGHT_REST, out);
    }
}
