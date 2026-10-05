package com.wf.mineassault.anim.constraint;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.MotionChannel;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.ModelFrames;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConstraintSolverTest {
    private static final ConstraintTarget.SemanticFrame GUN_GRIP =
            new ConstraintTarget.SemanticFrame("gun", RigRole.GRIP_LEFT);
    private static final ConstraintTarget.SemanticFrame MAG_GRAB =
            new ConstraintTarget.SemanticFrame("mag", RigRole.GRAB);
    private static final ConstraintTarget.SemanticFrame MAG_MOUNT =
            new ConstraintTarget.SemanticFrame("mag", RigRole.MOUNT);
    private static final ConstraintTarget.SemanticFrame GUN_SOCKET =
            new ConstraintTarget.SemanticFrame("gun", RigRole.MAG_SOCKET);

    private static Constraint constraint(ConstraintTarget owner, Constraint.Type type,
                                         ConstraintTarget target, float weight) {
        return new Constraint(owner, type, target, weight);
    }

    private static Matrix4f frame(float x, float y, float z) {
        return new Matrix4f().translation(x, y, z);
    }

    private static ConstraintSolver.Plan compile(List<Constraint> constraints, ConstraintTarget... refs) {
        return ConstraintSolver.compile(constraints, Set.of(refs));
    }

    @Test
    void fullAndPartialCopyTransformAndPositionPreserveExpectedComponents() {
        ConstraintTarget.SemanticFrame owner = new ConstraintTarget.SemanticFrame("mag", RigRole.MOUNT);
        ConstraintTarget.SemanticFrame target = new ConstraintTarget.SemanticFrame("gun", RigRole.MAG_SOCKET);
        Matrix4f source = new Matrix4f().translation(4, 2, -3).rotateY(0.8F).scale(2);
        Matrix4f current = new Matrix4f().translation(-2, 6, 5).rotateX(-0.3F).scale(1.5F);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(owner, current, target, source));

        compile(List.of(constraint(owner, Constraint.Type.COPY_TRANSFORM, target, 1)), owner, target)
                .evaluate(frames, new ConstraintSolver.Scratch());
        assertTrue(frames.get(owner).equals(source, 1e-5F), frames.get(owner) + " != " + source);

        current = new Matrix4f().translation(-2, 6, 5).rotateX(-0.3F).scale(1.5F);
        frames.put(owner, current);
        compile(List.of(constraint(owner, Constraint.Type.COPY_POSITION, target, 0.25F)), owner, target)
                .evaluate(frames, new ConstraintSolver.Scratch());
        assertEquals(-0.5F, frames.get(owner).m30(), 1e-6F);
        assertEquals(5, frames.get(owner).m31(), 1e-6F);
        assertEquals(3, frames.get(owner).m32(), 1e-6F);
        assertTrue(frames.get(owner).getNormalizedRotation(new Quaternionf()).transform(new Vector3f(1, 0, 0))
                .distance(current.getNormalizedRotation(new Quaternionf()).transform(new Vector3f(1, 0, 0))) < 1e-5F);
        assertEquals(1.5F, frames.get(owner).getScale(new Vector3f()).x, 1e-6F);
    }

    @Test
    void copyRotationLeavesPositionAndScaleAlone() {
        ConstraintTarget.SemanticFrame owner = new ConstraintTarget.SemanticFrame("arm", RigRole.GRIP_RIGHT);
        ConstraintTarget.SemanticFrame target = new ConstraintTarget.SemanticFrame("gun", RigRole.GRIP_RIGHT);
        Matrix4f original = new Matrix4f().translation(1, 2, 3).rotateX(0.2F).scale(0.5F);
        Matrix4f source = new Matrix4f().translation(9, -4, 2).rotateY(1.2F).scale(3);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(owner, original, target, source));

        compile(List.of(constraint(owner, Constraint.Type.COPY_ROTATION, target, 1)), owner, target)
                .evaluate(frames, new ConstraintSolver.Scratch());

        assertEquals(new Vector3f(1, 2, 3), frames.get(owner).getTranslation(new Vector3f()));
        assertEquals(0.5F, frames.get(owner).getScale(new Vector3f()).x, 1e-6F);
        Vector3f gotAxis = frames.get(owner).getUnnormalizedRotation(new Quaternionf()).normalize()
                .transform(new Vector3f(1, 0, 0));
        Vector3f expectedAxis = source.getUnnormalizedRotation(new Quaternionf()).normalize()
                .transform(new Vector3f(1, 0, 0));
        assertTrue(gotAxis.distance(expectedAxis) < 1e-5F, "got " + gotAxis + " expected " + expectedAxis);
    }

    @Test
    void aimMapsNegativeZToTargetAndPositiveYToTargetUp() {
        ConstraintTarget.SemanticFrame owner = new ConstraintTarget.SemanticFrame("optic", RigRole.SIGHT_EYE, "main");
        ConstraintTarget.SemanticFrame target = new ConstraintTarget.SemanticFrame("camera", RigRole.ROOT);
        Vector3f from = new Vector3f(1, -2, 0.5F);
        Vector3f direction = new Vector3f(2, 3, -4).normalize();
        Quaternionf targetRotation = new Quaternionf().rotateZ(0.5F);
        Matrix4f targetFrame = new Matrix4f().translation(new Vector3f(from).fma(8, direction))
                .rotate(targetRotation);
        Matrix4f ownerFrame = new Matrix4f().translation(from);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(owner, ownerFrame, target, targetFrame));

        compile(List.of(constraint(owner, Constraint.Type.AIM, target, 1)), owner, target)
                .evaluate(frames, new ConstraintSolver.Scratch());

        Vector3f actualForward = frames.get(owner).getNormalizedRotation(new Quaternionf())
                .transform(new Vector3f(0, 0, -1));
        Vector3f actualUp = frames.get(owner).getNormalizedRotation(new Quaternionf())
                .transform(new Vector3f(0, 1, 0));
        Vector3f expectedUp = targetRotation.transform(new Vector3f(0, 1, 0));
        expectedUp.fma(-expectedUp.dot(direction), direction).normalize();
        assertTrue(actualForward.distance(direction) < 1e-5F);
        assertTrue(actualUp.distance(expectedUp) < 1e-5F);
        assertEquals(from, frames.get(owner).getTranslation(new Vector3f()));
    }

    @Test
    void aimRejectsCoincidentTargetAndParallelUpAxis() {
        ConstraintTarget.SemanticFrame owner = new ConstraintTarget.SemanticFrame("optic", RigRole.SIGHT_EYE, "main");
        ConstraintTarget.SemanticFrame target = new ConstraintTarget.SemanticFrame("camera", RigRole.ROOT);
        ConstraintSolver.Plan plan = compile(List.of(constraint(owner, Constraint.Type.AIM, target, 1)), owner, target);
        Map<ConstraintTarget, Matrix4f> coincident = new java.util.HashMap<>(Map.of(owner, frame(0, 0, 0), target,
                frame(0, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> plan.evaluate(coincident, new ConstraintSolver.Scratch()));

        Map<ConstraintTarget, Matrix4f> parallel = new java.util.HashMap<>(Map.of(owner, frame(0, 0, 0), target,
                new Matrix4f().translation(0, 0, 1).rotateX((float) Math.PI / 2)));
        assertThrows(IllegalArgumentException.class, () -> plan.evaluate(parallel, new ConstraintSolver.Scratch()));
    }

    @Test
    void motionChannelsAreTypedAndTwoBoneTargetBlendsTheWristPosition() {
        ConstraintTarget.MotionFrame hand = new ConstraintTarget.MotionFrame("gun", MotionChannel.HAND_LEFT);
        Matrix4f current = frame(1, 2, 3);
        Matrix4f sample = frame(5, 6, 7);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(hand, current, MAG_GRAB, sample));

        compile(List.of(constraint(hand, Constraint.Type.TWO_BONE_IK, MAG_GRAB, 0.4F)), hand, MAG_GRAB)
                .evaluate(frames, new ConstraintSolver.Scratch());

        assertTrue(frames.get(hand).getTranslation(new Vector3f()).distance(new Vector3f(2.6F, 3.6F, 4.6F)) < 1e-5F);
        assertEquals("gun.motion.hand_left", hand.describe());
    }

    @Test
    void catalogRecognizesSingletonInterfaceAndMotionChannelReferences() {
        var semanticGltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"}},
                  {"name":"grip_l","translation":[0,0,1],"extras":{"mineassaultRole":"grip_left"}},
                  {"name":"eye_main","translation":[0,0,1],"extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"lens_main","translation":[0,0,-1],"mesh":0,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}}]}
                """).getAsJsonObject();
        var motionGltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"left_hand","extras":{"mineassaultMotionTarget":"hand_left"}},
                  {"name":"weapon","children":[0],"extras":{"mineassaultMotionTarget":"weapon"}}]}
                """).getAsJsonObject();
        SemanticRig semantic = SemanticRig.read(semanticGltf, ModelFrames.read(semanticGltf));
        MotionTargetRig motion = MotionTargetRig.read(motionGltf, ModelFrames.read(motionGltf));

        Set<ConstraintTarget> catalog = ConstraintSolver.catalog(Map.of("gun", semantic), Map.of("gun", motion));

        assertTrue(catalog.contains(GUN_GRIP));
        assertTrue(catalog.contains(new ConstraintTarget.SemanticFrame("gun", RigRole.SIGHT_EYE, "main")));
        assertTrue(catalog.contains(new ConstraintTarget.MotionFrame("gun", MotionChannel.HAND_LEFT)));
        assertTrue(catalog.contains(new ConstraintTarget.MotionFrame("gun", MotionChannel.WEAPON)));
        assertTrue(!catalog.contains(new ConstraintTarget.SemanticFrame("gun", RigRole.SIGHT_EYE)));
        assertThrows(IllegalArgumentException.class, () -> ConstraintSolver.compile(List.of(
                constraint(GUN_GRIP, Constraint.Type.COPY_POSITION,
                        new ConstraintTarget.SemanticFrame("gun", RigRole.MUZZLE), 1)),
                Map.of("gun", semantic), Map.of("gun", motion)));
    }

    @Test
    void constrainedTargetsEvaluateBeforeTheirOwnersAndPreserveParentRotation() {
        ConstraintTarget.SemanticFrame child = new ConstraintTarget.SemanticFrame("child", RigRole.MOUNT);
        ConstraintTarget.SemanticFrame parent = new ConstraintTarget.SemanticFrame("parent", RigRole.MOUNT);
        ConstraintTarget.SemanticFrame socket = new ConstraintTarget.SemanticFrame("gun", RigRole.MAG_SOCKET);
        Matrix4f childFrame = frame(0, 0, 0);
        Matrix4f parentFrame = frame(10, 0, 0);
        Matrix4f socketFrame = new Matrix4f().translation(2, 0, 0).rotateY((float) Math.PI / 2);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(
                child, childFrame, parent, parentFrame, socket, socketFrame));
        ConstraintSolver.Plan plan = compile(List.of(
                constraint(child, Constraint.Type.COPY_TRANSFORM, parent, 1),
                constraint(parent, Constraint.Type.COPY_TRANSFORM, socket, 1)), child, parent, socket);

        plan.evaluate(frames, new ConstraintSolver.Scratch());

        assertTrue(frames.get(parent).equals(socketFrame, 1e-5F));
        assertTrue(frames.get(child).equals(socketFrame, 1e-5F));
    }

    @Test
    void missingReferencesCyclesAndOverweightGroupsAreRejectedDuringCompile() {
        ConstraintTarget.SemanticFrame missing = new ConstraintTarget.SemanticFrame("gun", RigRole.MUZZLE);
        assertThrows(IllegalArgumentException.class, () -> ConstraintSolver.compile(
                List.of(constraint(GUN_SOCKET, Constraint.Type.COPY_TRANSFORM, MAG_GRAB, 1)), Set.of(GUN_SOCKET)));
        assertThrows(IllegalArgumentException.class, () -> compile(List.of(
                constraint(MAG_MOUNT, Constraint.Type.COPY_TRANSFORM, GUN_SOCKET, 1),
                constraint(GUN_SOCKET, Constraint.Type.COPY_TRANSFORM, MAG_MOUNT, 1)), MAG_MOUNT, GUN_SOCKET));
        assertThrows(IllegalArgumentException.class, () -> compile(List.of(
                constraint(MAG_MOUNT, Constraint.Type.COPY_POSITION, GUN_SOCKET, 0.7F),
                constraint(MAG_MOUNT, Constraint.Type.COPY_POSITION, MAG_GRAB, 0.4F)),
                MAG_MOUNT, GUN_SOCKET, MAG_GRAB));
        assertThrows(IllegalArgumentException.class, () -> compile(
                List.of(constraint(GUN_SOCKET, Constraint.Type.COPY_TRANSFORM, missing, 1)), GUN_SOCKET));
    }

    @Test
    void runtimeRejectsNonUniformConstraintFrames() {
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(
                GUN_SOCKET, frame(0, 0, 0), MAG_MOUNT, new Matrix4f().scaling(1, 2, 1)));
        ConstraintSolver.Plan plan = compile(List.of(
                constraint(MAG_MOUNT, Constraint.Type.COPY_TRANSFORM, GUN_SOCKET, 1)), MAG_MOUNT, GUN_SOCKET);
        assertThrows(IllegalArgumentException.class, () -> plan.evaluate(frames, new ConstraintSolver.Scratch()));
    }

    @Test
    void positionalTargetsUnderHiddenNodesStillResolveTheirTranslation() {
        ConstraintTarget.MotionFrame owner = new ConstraintTarget.MotionFrame("player", MotionChannel.HAND_LEFT);
        Matrix4f hidden = new Matrix4f().translation(0.3F, -0.1F, -0.6F).scale(0);
        Matrix4f wrist = new Matrix4f().rotationY(0.4F);
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(owner, wrist, GUN_GRIP, hidden));
        compile(List.of(constraint(owner, Constraint.Type.TWO_BONE_IK, GUN_GRIP, 1)), owner, GUN_GRIP)
                .evaluate(frames, new ConstraintSolver.Scratch());
        assertEquals(new Vector3f(0.3F, -0.1F, -0.6F), frames.get(owner).getTranslation(new Vector3f()));
        assertEquals(0.4F, frames.get(owner).getNormalizedRotation(new Quaternionf()).angle(), 1e-5F,
                "a positional constraint leaves the owner's orientation alone");
    }

    @Test
    void halfWeightCopyRotationIsTheSlerpMidpointAndMirroredFramesAreRejected() {
        ConstraintTarget.SemanticFrame owner = MAG_MOUNT;
        Map<ConstraintTarget, Matrix4f> frames = new java.util.HashMap<>(Map.of(
                owner, new Matrix4f().translation(1, 2, 3), GUN_SOCKET, new Matrix4f().rotationY(1.2F)));
        ConstraintSolver.Plan plan = compile(List.of(constraint(owner, Constraint.Type.COPY_ROTATION, GUN_SOCKET,
                0.5F)), owner, GUN_SOCKET);
        plan.evaluate(frames, new ConstraintSolver.Scratch());
        Quaternionf q = frames.get(owner).getNormalizedRotation(new Quaternionf());
        assertEquals(0.6F, q.angle(), 1e-5F);
        assertEquals(new Vector3f(1, 2, 3), frames.get(owner).getTranslation(new Vector3f()));

        frames.put(GUN_SOCKET, new Matrix4f().scale(-1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> plan.evaluate(frames, new ConstraintSolver.Scratch()));
    }
}
