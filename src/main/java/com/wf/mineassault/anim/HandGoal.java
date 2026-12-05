package com.wf.mineassault.anim;

import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.MotionTargetRig;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Player wrist goal of one hand, gun model units: {@code lerp(baseline, motion hand node, w)}. Baseline = grip role,
 * absent grip (or absent frame) => viewmodel rest; motion only when the target rig authors the hand channel. Gun
 * motion supplies geometry, never arm authority.
 */
public final class HandGoal {
    /** View-space wrist rests, metres from the eye. */
    static final Vector3fc RIGHT_REST = new Vector3f(0.18F, -0.20F, 0.12F);
    static final Vector3fc LEFT_REST = new Vector3f(-0.30F, -0.36F, 0.16F);

    private final boolean left, hasGrip, hasMotion;
    private final Vector3f point = new Vector3f(), motion = new Vector3f();

    public HandGoal(SemanticRig semantic, @Nullable MotionTargetRig motionTargets, boolean left) {
        this.left = left;
        hasGrip = semantic.has(left ? RigRole.GRIP_LEFT : RigRole.GRIP_RIGHT);
        MotionChannel channel = left ? MotionChannel.HAND_LEFT : MotionChannel.HAND_RIGHT;
        hasMotion = motionTargets != null && motionTargets.get(channel) != null;
    }

    /** {@code explicitWeight}: blended weight of clips authoring this hand's channel, [0, 1]. */
    public Vector3f resolve(float explicitWeight, int animatedTarget, @Nullable Matrix4fc grip, Matrix4f[] current,
                            Matrix4fc viewToModel, Vector3f out) {
        if (!Float.isFinite(explicitWeight) || explicitWeight < 0 || explicitWeight > 1) {
            throw new IllegalArgumentException("explicit hand target weight must be finite in [0, 1]");
        }
        if (hasGrip && grip != null) {
            grip.getTranslation(out);
        } else {
            viewToModel.transformPosition(left ? LEFT_REST : RIGHT_REST, out);
        }
        if (hasMotion && animatedTarget >= 0 && animatedTarget < current.length && explicitWeight > 0) {
            out.lerp(current[animatedTarget].getTranslation(motion), explicitWeight);
        }
        return out;
    }
}
