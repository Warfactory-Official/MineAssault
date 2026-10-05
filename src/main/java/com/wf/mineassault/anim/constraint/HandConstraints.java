package com.wf.mineassault.anim.constraint;

import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Player wrist goal per hand: {@code TWO_BONE_IK} to the grip role (absent support grip => viewmodel rest), plus the
 * motion hand channel when the target rig authors one. Weights {@code [1 - w, w]}, {@code w} = channel weight.
 */
public record HandConstraints(ConstraintTarget.MotionFrame owner, ConstraintTarget baseline,
                              @Nullable ConstraintTarget.MotionFrame motion, boolean baselineIsGrip,
                              ConstraintSolver.Plan plan) {
    public static final String PLAYER = "player";
    public static final String VIEWMODEL_REST = "viewmodel_rest";

    public static HandConstraints build(String component, SemanticRig semantic,
                                        @Nullable MotionTargetRig motionTargets, boolean left) {
        RigRole gripRole = left ? RigRole.GRIP_LEFT : RigRole.GRIP_RIGHT;
        MotionChannel channel = left ? MotionChannel.HAND_LEFT : MotionChannel.HAND_RIGHT;
        ConstraintTarget.MotionFrame owner = new ConstraintTarget.MotionFrame(PLAYER, channel);
        ConstraintTarget.MotionFrame rest = new ConstraintTarget.MotionFrame(VIEWMODEL_REST, channel);
        boolean hasGrip = semantic.has(gripRole);
        ConstraintTarget baseline = hasGrip ? new ConstraintTarget.SemanticFrame(component, gripRole) : rest;
        ConstraintTarget.MotionFrame motion = motionTargets != null && motionTargets.get(channel) != null
                ? new ConstraintTarget.MotionFrame(component, channel) : null;
        List<Constraint> definitions = new ArrayList<>(2);
        definitions.add(new Constraint(owner, Constraint.Type.TWO_BONE_IK, baseline, 1));
        if (motion != null) definitions.add(new Constraint(owner, Constraint.Type.TWO_BONE_IK, motion, 0));
        ConstraintSolver.Plan plan = ConstraintSolver.compile(definitions, Map.of(component, semantic),
                motionTargets == null ? Map.of() : Map.of(component, motionTargets), Set.of(owner, rest));
        return new HandConstraints(owner, baseline, motion, hasGrip, plan);
    }
}
