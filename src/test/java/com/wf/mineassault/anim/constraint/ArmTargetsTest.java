package com.wf.mineassault.anim.constraint;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.MotionTargetRig;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.pack.ModelFrames;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ArmTargetsTest {
    @Test
    void canonicalHandContactUsesTypedWeightedConstraints() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"grip_r","translation":[1,2,3],"extras":{"mineassaultRole":"grip_right"}},
                  {"name":"gun","children":[2],"extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"arm_right_hand","extras":{"mineassaultMotionTarget":"hand_right"}}]}
                """).getAsJsonObject();
        SemanticRig semantic = SemanticRig.read(gltf, ModelFrames.read(gltf));
        MotionTargetRig motionTargets = MotionTargetRig.read(gltf, ModelFrames.read(gltf));
        ArmTargets.ConstraintBinding binding = ArmTargets.constraints("test:rifle", semantic, motionTargets, false);
        Matrix4f[] current = {new Matrix4f().translation(1, 2, 3), new Matrix4f().translation(-4, 5, 6)};

        Vector3f grip = binding.resolve(0F, 1, current[0], current, new Matrix4f(), false, new Vector3f());
        Vector3f authored = binding.resolve(1F, 1, current[0], current, new Matrix4f(), false, new Vector3f());
        Vector3f transitioning = binding.resolve(0.5F, 1, current[0], current, new Matrix4f(), false, new Vector3f());

        assertEquals(new Vector3f(1, 2, 3), grip);
        assertEquals(new Vector3f(-4, 5, 6), authored);
        assertEquals(new Vector3f(-1.5F, 3.5F, 4.5F), transitioning);
        assertEquals(1, current[0].m30(), 0, "the contact constraints never mutate the gun palette");
    }

    @Test
    void missingSupportGripUsesViewmodelRest() {
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"grip_r","translation":[1,2,3],"extras":{"mineassaultRole":"grip_right"}},
                  {"name":"gun","extras":{"mineassaultMotionTarget":"weapon"}}]}
                """).getAsJsonObject();
        ArmTargets.ConstraintBinding binding = ArmTargets.constraints("test:rifle",
                SemanticRig.read(gltf, ModelFrames.read(gltf)), MotionTargetRig.read(gltf, ModelFrames.read(gltf)), true);
        Matrix4f viewToModel = new Matrix4f().translation(0.3F, -0.2F, -0.1F).rotateY(0.6F);
        Vector3f rest = binding.resolve(0, -1, null, new Matrix4f[0], viewToModel, true, new Vector3f());

        assertEquals(viewToModel.transformPosition(new Vector3f(ArmTargets.LEFT_REST)), rest);
    }
}
