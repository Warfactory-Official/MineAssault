package com.wf.mineassault.anim.constraint;

import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.RigNode;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticRig;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Minimal deterministic evaluator for semantic-frame and motion-channel relationships. */
public final class ConstraintSolver {
    private static final float WEIGHT_EPSILON = 1e-5F;
    private static final float AXIS_EPSILON = 1e-10F;

    private ConstraintSolver() { }

    /** Build the typed reference catalog used by definition/load validation. */
    public static Set<ConstraintTarget> catalog(Map<String, SemanticRig> components,
                                                Map<String, MotionTargetRig> motionTargets) {
        Set<ConstraintTarget> refs = new HashSet<>();
        components.forEach((component, rig) -> {
            rig.roles().keySet().forEach(role -> refs.add(new ConstraintTarget.SemanticFrame(component, role)));
            for (SemanticInterface semanticInterface : rig.interfaces().values()) {
                semanticInterface.nodes().keySet().forEach(role -> refs.add(new ConstraintTarget.SemanticFrame(
                        component, role, semanticInterface.id())));
            }
        });
        motionTargets.forEach((component, rig) -> rig.channels().keySet().forEach(channel ->
                refs.add(new ConstraintTarget.MotionFrame(component, channel))));
        return Set.copyOf(refs);
    }

    /** Compile validates references and weights, detects dependency cycles, and fixes a stable evaluation order. */
    public static Plan compile(List<Constraint> constraints, Set<ConstraintTarget> availableReferences) {
        LinkedHashMap<ConstraintTarget, List<Constraint>> byOwner = new LinkedHashMap<>();
        for (Constraint constraint : constraints) {
            if (!availableReferences.contains(constraint.owner())) {
                throw new IllegalArgumentException("missing constraint owner " + constraint.owner().describe());
            }
            if (!availableReferences.contains(constraint.target())) {
                throw new IllegalArgumentException("missing constraint target " + constraint.target().describe());
            }
            byOwner.computeIfAbsent(constraint.owner(), ignored -> new ArrayList<>()).add(constraint);
        }
        for (var entry : byOwner.entrySet()) {
            Constraint.Type type = entry.getValue().getFirst().type();
            float totalWeight = 0;
            for (Constraint constraint : entry.getValue()) {
                if (constraint.type() != type) {
                    throw new IllegalArgumentException("constraint owner " + entry.getKey().describe()
                            + " mixes types " + type + " and " + constraint.type());
                }
                totalWeight += constraint.weight();
            }
            if (totalWeight > 1 + WEIGHT_EPSILON) {
                throw new IllegalArgumentException("constraint weights for " + entry.getKey().describe()
                        + " sum to " + totalWeight + ", above 1");
            }
        }

        List<ConstraintTarget> owners = new ArrayList<>(byOwner.keySet());
        Map<ConstraintTarget, Integer> state = new HashMap<>();
        List<ConstraintTarget> evaluationOrder = new ArrayList<>(owners.size());
        for (ConstraintTarget owner : owners) visit(owner, byOwner, state, evaluationOrder, new ArrayList<>());
        List<List<Constraint>> ordered = evaluationOrder.stream().map(byOwner::get).toList();
        return new Plan(ordered);
    }

    /** Definition/load validation overload using the actual semantic and motion-target rigs. */
    public static Plan compile(List<Constraint> constraints, Map<String, SemanticRig> components,
                               Map<String, MotionTargetRig> motionTargets) {
        return compile(constraints, components, motionTargets, Set.of());
    }

    /** {@code external}: runtime-owned frames (player wrists, view rests) outside every model rig. */
    public static Plan compile(List<Constraint> constraints, Map<String, SemanticRig> components,
                               Map<String, MotionTargetRig> motionTargets, Set<ConstraintTarget> external) {
        for (Constraint constraint : constraints) {
            validateReference(constraint.owner(), components, motionTargets);
            validateReference(constraint.target(), components, motionTargets);
        }
        Set<ConstraintTarget> available = new HashSet<>(catalog(components, motionTargets));
        available.addAll(external);
        return compile(constraints, available);
    }

    private static void validateReference(ConstraintTarget reference, Map<String, SemanticRig> components,
                                          Map<String, MotionTargetRig> motionTargets) {
        if (reference instanceof ConstraintTarget.SemanticFrame frameReference) {
            SemanticRig rig = components.get(frameReference.component());
            if (rig == null) return;
            Matrix4f frame = semanticFrame(rig, frameReference);
            if (frame != null) validateFrame(frame, frameReference.describe());
        } else if (reference instanceof ConstraintTarget.MotionFrame motionReference) {
            MotionTargetRig rig = motionTargets.get(motionReference.component());
            if (rig == null) return;
            var node = rig.get(motionReference.channel());
            if (node != null) validateFrame(node.referenceTransform(), motionReference.describe());
        }
    }

    private static Matrix4f semanticFrame(SemanticRig rig, ConstraintTarget.SemanticFrame reference) {
        if (reference.interfaceId() == null) {
            RigNode node = rig.get(reference.role());
            return node == null ? null : node.referenceTransform();
        }
        SemanticInterface semanticInterface = rig.interfaceById(reference.interfaceId());
        if (semanticInterface == null) return null;
        RigNode node = semanticInterface.get(reference.role());
        return node == null ? null : node.referenceTransform();
    }

    private static void visit(ConstraintTarget owner, Map<ConstraintTarget, List<Constraint>> byOwner,
                              Map<ConstraintTarget, Integer> state, List<ConstraintTarget> ordered,
                              List<ConstraintTarget> path) {
        int status = state.getOrDefault(owner, 0);
        if (status == 2) return;
        if (status == 1) {
            int first = path.indexOf(owner);
            List<String> cycle = new ArrayList<>();
            for (int i = first; i < path.size(); i++) cycle.add(path.get(i).describe());
            cycle.add(owner.describe());
            throw new IllegalArgumentException("constraint cycle: " + String.join(" -> ", cycle));
        }
        state.put(owner, 1);
        path.add(owner);
        for (Constraint constraint : byOwner.get(owner)) {
            if (byOwner.containsKey(constraint.target())) {
                visit(constraint.target(), byOwner, state, ordered, path);
            }
        }
        path.removeLast();
        state.put(owner, 2);
        ordered.add(owner);
    }

    /** Per-evaluation scratch. Reuse it on the render/animation thread; instances are not thread-safe. */
    public static final class Scratch {
        private final Matrix4f base = new Matrix4f();
        private final Matrix3f basis = new Matrix3f();
        private final Quaternionf baseRotation = new Quaternionf();
        private final Quaternionf targetRotation = new Quaternionf();
        private final Quaternionf blendedRotation = new Quaternionf();
        private final Vector3f basePosition = new Vector3f();
        private final Vector3f baseScale = new Vector3f();
        private final Vector3f position = new Vector3f();
        private final Vector3f scale = new Vector3f();
        private final Vector3f targetScale = new Vector3f();
        private final Vector3f targetPosition = new Vector3f();
        private final Vector3f forward = new Vector3f();
        private final Vector3f up = new Vector3f();
        private final Vector3f right = new Vector3f();
        private final Vector3f back = new Vector3f();
    }

    /** A compiled stable order. Each owner group blends from its current frame and preserves its residual weight. */
    public static final class Plan {
        private final List<List<Constraint>> groups;
        private final int constraintCount;

        private Plan(List<List<Constraint>> groups) {
            this.groups = groups.stream().map(List::copyOf).toList();
            this.constraintCount = this.groups.stream().mapToInt(List::size).sum();
        }

        public int constraintCount() {
            return constraintCount;
        }

        /** Mutates the owner frame entries in {@code frames}; all references must be present as compiled. */
        public void evaluate(Map<ConstraintTarget, Matrix4f> frames, Scratch scratch) {
            evaluate(frames, null, scratch);
        }

        /**
         * Evaluate with runtime weights in compiled constraint order. Null uses each constraint's definition weight;
         * otherwise the caller supplies a reusable array of {@link #constraintCount()} values in [0, 1].
         */
        public void evaluate(Map<ConstraintTarget, Matrix4f> frames, float[] weights, Scratch scratch) {
            if (weights != null && weights.length != constraintCount()) {
                throw new IllegalArgumentException("expected " + constraintCount() + " constraint weights, got "
                        + weights.length);
            }
            int weightOffset = 0;
            for (List<Constraint> group : groups) {
                Constraint first = group.getFirst();
                boolean positional = positional(first.type());
                Matrix4f owner = positional ? requirePosition(frames, first.owner())
                        : requireFrame(frames, first.owner());
                if (positional) {
                    evaluatePosition(group, owner, weights, weightOffset, frames, scratch);
                    weightOffset += group.size();
                    continue;
                }
                scratch.base.set(owner);
                readBase(scratch.base, scratch);
                float totalWeight = 0;
                for (int i = 0; i < group.size(); i++) {
                    totalWeight += weight(group.get(i), weights, weightOffset + i);
                }
                if (totalWeight > 1 + WEIGHT_EPSILON) {
                    throw new IllegalArgumentException("runtime constraint weights for " + first.owner().describe()
                            + " sum to " + totalWeight + ", above 1");
                }
                float residual = Math.max(0, 1 - totalWeight);

                scratch.position.set(scratch.basePosition);
                scratch.scale.set(scratch.baseScale);
                scratch.blendedRotation.set(scratch.baseRotation);
                switch (first.type()) {
                    case COPY_TRANSFORM -> {
                        scratch.position.mul(residual);
                        scratch.scale.mul(residual);
                        scratch.blendedRotation.set(0, 0, 0, 0);
                        quaternionContribution(scratch, scratch.baseRotation, residual);
                    }
                    case COPY_ROTATION, AIM -> {
                        scratch.blendedRotation.set(0, 0, 0, 0);
                        quaternionContribution(scratch, scratch.baseRotation, residual);
                    }
                }

                for (int i = 0; i < group.size(); i++) {
                    Constraint constraint = group.get(i);
                    float weight = weight(constraint, weights, weightOffset + i);
                    if (weight == 0) continue;
                    Matrix4f target = requireFrame(frames, constraint.target());
                    switch (constraint.type()) {
                        case COPY_TRANSFORM -> {
                            target.getTranslation(scratch.targetPosition);
                            scratch.position.fma(weight, scratch.targetPosition);
                            target.getScale(scratch.targetScale);
                            scratch.scale.fma(weight, scratch.targetScale);
                            target.getUnnormalizedRotation(scratch.targetRotation).normalize();
                            quaternionContribution(scratch, scratch.targetRotation, weight);
                        }
                            case COPY_ROTATION -> {
                            target.getUnnormalizedRotation(scratch.targetRotation).normalize();
                            quaternionContribution(scratch, scratch.targetRotation, weight);
                        }
                        case AIM -> {
                            aim(scratch.basePosition, target, scratch);
                            quaternionContribution(scratch, scratch.targetRotation, weight);
                        }
                    }
                }
                normalizeQuaternion(scratch.blendedRotation, first.owner());
                owner.identity().translation(scratch.position).rotate(scratch.blendedRotation)
                        .scale(scratch.scale.x, scratch.scale.y, scratch.scale.z);
                weightOffset += group.size();
            }
        }

        /** Translation-only blend; owner rotation/scale untouched, targets may be degenerate (hidden nodes). */
        private static void evaluatePosition(List<Constraint> group, Matrix4f owner, float[] weights, int offset,
                                             Map<ConstraintTarget, Matrix4f> frames, Scratch scratch) {
            float totalWeight = 0;
            for (int i = 0; i < group.size(); i++) totalWeight += weight(group.get(i), weights, offset + i);
            if (totalWeight > 1 + WEIGHT_EPSILON) {
                throw new IllegalArgumentException("runtime constraint weights for " + group.getFirst().owner().describe()
                        + " sum to " + totalWeight + ", above 1");
            }
            owner.getTranslation(scratch.position).mul(Math.max(0, 1 - totalWeight));
            for (int i = 0; i < group.size(); i++) {
                Constraint constraint = group.get(i);
                float weight = weight(constraint, weights, offset + i);
                if (weight == 0) continue;
                requirePosition(frames, constraint.target()).getTranslation(scratch.targetPosition);
                scratch.position.fma(weight, scratch.targetPosition);
            }
            owner.setTranslation(scratch.position);
        }

        private static float weight(Constraint constraint, float[] weights, int index) {
            float weight = weights == null ? constraint.weight() : weights[index];
            if (!Float.isFinite(weight) || weight < 0 || weight > 1) {
                throw new IllegalArgumentException("runtime constraint weight must be finite in [0, 1]");
            }
            return weight;
        }
    }

    private static boolean positional(Constraint.Type type) {
        return type == Constraint.Type.COPY_POSITION || type == Constraint.Type.TWO_BONE_IK;
    }

    private static Matrix4f requirePosition(Map<ConstraintTarget, Matrix4f> frames, ConstraintTarget reference) {
        Matrix4f frame = frames.get(reference);
        if (frame == null) throw new IllegalArgumentException("unresolved constraint frame " + reference.describe());
        if (!Float.isFinite(frame.m30()) || !Float.isFinite(frame.m31()) || !Float.isFinite(frame.m32())) {
            throw new IllegalArgumentException(reference.describe() + " has a non-finite position");
        }
        return frame;
    }

    private static Matrix4f requireFrame(Map<ConstraintTarget, Matrix4f> frames, ConstraintTarget reference) {
        Matrix4f frame = frames.get(reference);
        if (frame == null) throw new IllegalArgumentException("unresolved constraint frame " + reference.describe());
        validateFrame(frame, reference.describe());
        return frame;
    }

    private static void validateFrame(Matrix4fc frame, String description) {
        float sx = length(frame.m00(), frame.m01(), frame.m02());
        float sy = length(frame.m10(), frame.m11(), frame.m12());
        float sz = length(frame.m20(), frame.m21(), frame.m22());
        float determinant = frame.determinant3x3();
        if (!Float.isFinite(sx) || !Float.isFinite(sy) || !Float.isFinite(sz) || sx < 1e-6F || sy < 1e-6F
                || sz < 1e-6F || !Float.isFinite(determinant) || determinant < 1e-8F
                || !Float.isFinite(frame.m30()) || !Float.isFinite(frame.m31()) || !Float.isFinite(frame.m32())
                || Math.abs(frame.m03()) > 1e-5F || Math.abs(frame.m13()) > 1e-5F
                || Math.abs(frame.m23()) > 1e-5F || Math.abs(frame.m33() - 1) > 1e-5F) {
            throw new IllegalArgumentException(description + " has a non-finite, degenerate or mirrored affine frame");
        }
        if (Math.abs(sx - sy) > 1e-4F * Math.max(sx, sy) || Math.abs(sx - sz) > 1e-4F * Math.max(sx, sz)) {
            throw new IllegalArgumentException(description + " must have uniform scale for constraint evaluation");
        }
        float xy = frame.m00() * frame.m10() + frame.m01() * frame.m11() + frame.m02() * frame.m12();
        float xz = frame.m00() * frame.m20() + frame.m01() * frame.m21() + frame.m02() * frame.m22();
        float yz = frame.m10() * frame.m20() + frame.m11() * frame.m21() + frame.m12() * frame.m22();
        if (Math.abs(xy) > 1e-4F * sx * sy || Math.abs(xz) > 1e-4F * sx * sz
                || Math.abs(yz) > 1e-4F * sy * sz) {
            throw new IllegalArgumentException(description + " has shear and cannot be a constraint frame");
        }
    }

    private static float length(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static void readBase(Matrix4f base, Scratch scratch) {
        base.getTranslation(scratch.basePosition);
        base.getScale(scratch.baseScale);
        base.getUnnormalizedRotation(scratch.baseRotation).normalize();
        scratch.blendedRotation.set(0, 0, 0, 0);
    }

    private static void quaternionContribution(Scratch scratch, Quaternionf rotation, float weight) {
        if (scratch.blendedRotation.lengthSquared() > 1e-12F
                && scratch.blendedRotation.dot(rotation) < 0) {
            scratch.targetRotation.set(-rotation.x, -rotation.y, -rotation.z, -rotation.w);
            rotation = scratch.targetRotation;
        }
        scratch.blendedRotation.x += rotation.x * weight;
        scratch.blendedRotation.y += rotation.y * weight;
        scratch.blendedRotation.z += rotation.z * weight;
        scratch.blendedRotation.w += rotation.w * weight;
    }

    private static void normalizeQuaternion(Quaternionf rotation, ConstraintTarget owner) {
        float lengthSquared = rotation.lengthSquared();
        if (!(lengthSquared > 1e-12F) || !Float.isFinite(lengthSquared)) {
            throw new IllegalArgumentException("constraint blend has no valid orientation for " + owner.describe());
        }
        rotation.normalize();
    }

    /** AIM maps owner local -Z toward target origin, with target local +Y as the desired up direction. */
    private static void aim(Vector3f origin, Matrix4fc target, Scratch scratch) {
        target.getTranslation(scratch.targetPosition);
        scratch.targetPosition.sub(origin, scratch.forward);
        if (scratch.forward.lengthSquared() < AXIS_EPSILON) {
            throw new IllegalArgumentException("AIM target coincides with owner origin");
        }
        scratch.forward.normalize();
        target.getUnnormalizedRotation(scratch.targetRotation).normalize();
        scratch.targetRotation.transform(scratch.up.set(0, 1, 0));
        scratch.up.fma(-scratch.up.dot(scratch.forward), scratch.forward);
        if (scratch.up.lengthSquared() < AXIS_EPSILON) {
            throw new IllegalArgumentException("AIM target up axis is parallel to its direction");
        }
        scratch.up.normalize();
        scratch.back.set(scratch.forward).negate();
        scratch.up.cross(scratch.back, scratch.right).normalize();
        scratch.back.cross(scratch.right, scratch.up).normalize();
        scratch.basis.identity().setColumn(0, scratch.right).setColumn(1, scratch.up).setColumn(2, scratch.back);
        scratch.targetRotation.setFromNormalized(scratch.basis);
    }
}
