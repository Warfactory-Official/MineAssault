package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelAnchors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotionRigTest {
    @Test
    void sourceAndTargetChannelsResolveByRoleInsteadOfNodeNames() {
        JsonObject source = JsonParser.parseString("""
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v1"}},"nodes":[
                  {"name":"controller_a","extras":{"mineassaultMotionChannel":"hand_left"}},
                  {"name":"controller_b","extras":{"mineassaultMotionChannel":"weapon"}}]}
                """).getAsJsonObject();
        MotionRig rig = MotionRig.read(source, ModelAnchors.read(source));
        assertEquals("controller_a", rig.require(MotionChannel.HAND_LEFT).gltfNodeName());
        assertEquals(0, rig.require(MotionChannel.HAND_LEFT).referenceTransform().m31(), 1e-6F);

        JsonObject target = JsonParser.parseString("""
                {"nodes":[
                  {"name":"different_root","extras":{"mineassaultMotionTarget":"weapon"}},
                  {"name":"hand_l_target","extras":{"mineassaultMotionTarget":"hand_left"}}]}
                """).getAsJsonObject();
        MotionTargetRig targets = MotionTargetRig.read(target, ModelAnchors.read(target));
        assertEquals("different_root", targets.get(MotionChannel.WEAPON).gltfNodeName());
        assertEquals("hand_l_target", targets.get(MotionChannel.HAND_LEFT).gltfNodeName());
    }

    @Test
    void ambiguousMotionChannelIsRejected() {
        JsonObject gltf = JsonParser.parseString("""
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v1"}},"nodes":[
                  {"name":"first","extras":{"mineassaultMotionChannel":"weapon"}},
                  {"name":"second","extras":{"mineassaultMotionChannel":"weapon"}}]}
                """).getAsJsonObject();
        assertThrows(IllegalArgumentException.class,
                () -> MotionRig.read(gltf, ModelAnchors.read(gltf)));
    }

    @Test
    void sourceChannelsMustUseIdentitySceneRootFramesForCanonicalDeltas() {
        JsonObject gltf = JsonParser.parseString("""
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v1"}},"nodes":[
                  {"name":"parent","children":[1]},
                  {"name":"hand","extras":{"mineassaultMotionChannel":"hand_left"}},
                  {"name":"weapon","extras":{"mineassaultMotionChannel":"weapon"}}]}
                """).getAsJsonObject();

        assertThrows(IllegalArgumentException.class, () -> MotionRig.read(gltf, ModelAnchors.read(gltf)));
    }

    @Test
    void unnormalizedMotionChannelsAreRejected() {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[{"name":"weapon","extras":{"mineassaultMotionChannel":"weapon"}}]}
                """).getAsJsonObject();

        assertThrows(IllegalArgumentException.class, () -> MotionRig.read(gltf, ModelAnchors.read(gltf)));
    }
}
