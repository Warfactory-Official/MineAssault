package com.wf.mineassault.anim.constraint;

/**
 * One weighted transform relationship. Constraints are evaluated as a grouped blend per owner frame.
 * TODO(stage 7): operation procedures must provide smoothly sampled weights without rebuilding constraint plans.
 */
public record Constraint(ConstraintTarget owner, Type type, ConstraintTarget target, float weight) {
    public Constraint {
        if (owner == null || type == null || target == null) throw new IllegalArgumentException("constraint refs/type required");
        if (!Float.isFinite(weight) || weight < 0 || weight > 1) {
            throw new IllegalArgumentException("constraint weight must be finite in [0, 1]");
        }
    }

    public enum Type {
        COPY_TRANSFORM,
        COPY_POSITION,
        COPY_ROTATION,
        AIM,
        /** Blends a wrist goal; the arm solver then resolves the two bone chain to this target. */
        TWO_BONE_IK
    }
}
