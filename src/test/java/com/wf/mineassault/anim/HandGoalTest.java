package com.wf.mineassault.anim;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.MotionTargetRig;
import com.wf.mineassault.pack.SemanticRig;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HandGoalTest {
    @Test
    void gripToMotionLerp() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"grip_r","translation":[1,2,3],"extras":{"mineassaultRole":"grip_right"}},
                  {"name":"gun","children":[2],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"arm_right_hand","extras":{"mineassaultMotionTarget":"hand_right"}}]}
                """).getAsJsonObject();
        SemanticRig semantic = SemanticRig.read(gltf, ModelFrames.read(gltf));
        MotionTargetRig motionTargets = MotionTargetRig.read(gltf, ModelFrames.read(gltf));
        HandGoal goal = new HandGoal(semantic, motionTargets, false);
        Matrix4f[] current = {new Matrix4f().translation(1, 2, 3), new Matrix4f().translation(-4, 5, 6)};

        assertEquals(new Vector3f(1, 2, 3), goal.resolve(0F, 1, current[0], current, new Matrix4f(), new Vector3f()));
        assertEquals(new Vector3f(-4, 5, 6), goal.resolve(1F, 1, current[0], current, new Matrix4f(), new Vector3f()));
        assertEquals(new Vector3f(-1.5F, 3.5F, 4.5F),
                goal.resolve(0.5F, 1, current[0], current, new Matrix4f(), new Vector3f()));
        assertEquals(1, current[0].m30(), 0, "gun palette never mutated");
    }

    @Test
    void missingSupportGripUsesViewmodelRest() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"grip_r","translation":[1,2,3],"extras":{"mineassaultRole":"grip_right"}},
                  {"name":"gun","extras":{"mineassaultMotionTarget":"weapon"}}]}
                """).getAsJsonObject();
        HandGoal goal = new HandGoal(SemanticRig.read(gltf, ModelFrames.read(gltf)),
                MotionTargetRig.read(gltf, ModelFrames.read(gltf)), true);
        Matrix4f viewToModel = new Matrix4f().translation(0.3F, -0.2F, -0.1F).rotateY(0.6F);

        assertEquals(viewToModel.transformPosition(new Vector3f(HandGoal.LEFT_REST)),
                goal.resolve(0, -1, null, new Matrix4f[0], viewToModel, new Vector3f()));
    }

    @Test
    void rightHandWithoutGripFrameUsesRest() {
        var gltf = JsonParser.parseString("""
                {"nodes":[{"name":"gun","extras":{"mineassaultMotionTarget":"weapon"}}]}
                """).getAsJsonObject();
        HandGoal goal = new HandGoal(SemanticRig.read(gltf, ModelFrames.read(gltf)), null, false);
        assertEquals(new Vector3f(HandGoal.RIGHT_REST),
                goal.resolve(0, -1, null, new Matrix4f[0], new Matrix4f(), new Vector3f()));
    }
}
