package com.wf.mineassault.client.view;

import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.constraint.ConstraintSolver;
import com.wf.mineassault.anim.constraint.ConstraintTarget;
import com.wf.mineassault.anim.constraint.HandConstraints;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.HashMap;
import java.util.Map;

/** Resolves player-owned hand goals; gun motion supplies geometry, never arm authority. */
final class ArmTargets {
    /** View-space wrist rests, metres from the eye. Used when an optional grip is absent. */
    static final Vector3fc RIGHT_REST = new Vector3f(0.18F, -0.20F, 0.12F);
    static final Vector3fc LEFT_REST = new Vector3f(-0.30F, -0.36F, 0.16F);

    private ArmTargets() { }

    /** Runtime frames for one hand's {@link HandConstraints}. */
    static final class ConstraintBinding {
        private final HandConstraints hand;
        private final ConstraintSolver.Scratch scratch = new ConstraintSolver.Scratch();
        private final Map<ConstraintTarget, Matrix4f> frames = new HashMap<>();
        private final Matrix4f ownerFrame = new Matrix4f();
        private final Matrix4f baselineFrame = new Matrix4f();
        private final Matrix4f motionFrame = new Matrix4f();
        private final Vector3f point = new Vector3f();
        private final float[] weights;

        ConstraintBinding(HandConstraints hand) {
            this.hand = hand;
            weights = new float[hand.plan().constraintCount()];
            frames.put(hand.owner(), ownerFrame);
            frames.put(hand.baseline(), baselineFrame);
            if (hand.motion() != null) frames.put(hand.motion(), motionFrame);
        }

        /** {@code explicitWeight}: blended weight of clips authoring this hand's motion channel, [0, 1]. */
        Vector3f resolve(float explicitWeight, int animatedTarget, @Nullable Matrix4fc grip, Matrix4f[] current,
                         Matrix4fc viewToModel, boolean left, Vector3f out) {
            if (!Float.isFinite(explicitWeight) || explicitWeight < 0 || explicitWeight > 1) {
                throw new IllegalArgumentException("explicit hand target weight must be finite in [0, 1]");
            }
            if (hand.baselineIsGrip() && grip != null) {
                baselineFrame.set(grip);
            } else {
                viewToModel.transformPosition(left ? LEFT_REST : RIGHT_REST, point);
                baselineFrame.translation(point);
            }
            boolean motion = hand.motion() != null && animatedTarget >= 0 && animatedTarget < current.length;
            if (motion) motionFrame.translation(current[animatedTarget].getTranslation(point));
            if (hand.motion() != null) {
                float w = motion ? explicitWeight : 0;
                weights[0] = 1 - w;
                weights[1] = w;
            } else {
                weights[0] = 1;
            }
            hand.plan().evaluate(frames, weights, scratch);
            return ownerFrame.getTranslation(out);
        }
    }

    /** Built once per gun rig, not once per rendered frame. */
    static ConstraintBinding constraints(String component, SemanticRig semantic, MotionTargetRig motionTargets,
                                         boolean left) {
        return new ConstraintBinding(HandConstraints.build(component, semantic, motionTargets, left));
    }
}
