package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelFrames;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotionRigTest {
    private static final String NORMALIZED = "{\"mineassaultMotionNormalization\":{\"canonicalFrame\":\"mineassault-v2\"}}";

    private static MotionRig source(String nodes) {
        JsonObject gltf = JsonParser.parseString("{\"extras\":" + NORMALIZED + ",\"nodes\":[" + nodes + "]}")
                .getAsJsonObject();
        return MotionRig.read(gltf, ModelFrames.read(gltf));
    }

    private static MotionTargetRig target(String nodes) {
        JsonObject gltf = JsonParser.parseString("{\"nodes\":[" + nodes + "]}").getAsJsonObject();
        return MotionTargetRig.read(gltf, ModelFrames.read(gltf));
    }

    @Test
    void channelsAndContactsResolveByMetadataInsteadOfNodeNames() {
        MotionRig rig = source("""
                {"name":"controller_b","children":[1,2,3],"extras":{"mineassaultMotionChannel":"weapon"}},
                {"name":"controller_a","extras":{"mineassaultMotionChannel":"hand_left"}},
                {"name":"pivot","extras":{"mineassaultMotionContact":"grip_right"}},
                {"name":"guard","translation":[0,0.05,-0.3],"extras":{"mineassaultMotionContact":"grip_left"}}
                """);
        assertEquals("controller_a", rig.require(MotionChannel.HAND_LEFT).gltfNodeName());
        assertEquals(-0.3F, rig.contacts().get(RigRole.GRIP_LEFT).localTransform().m32(), 1e-6F);

        MotionTargetRig targets = target("""
                {"name":"different_root","children":[1],"extras":{"mineassaultMotionTarget":"weapon"}},
                {"name":"hand_l_target","extras":{"mineassaultMotionTarget":"hand_left"}}
                """);
        assertEquals("different_root", targets.get(MotionChannel.WEAPON).gltfNodeName());
        assertEquals("hand_l_target", targets.get(MotionChannel.HAND_LEFT).gltfNodeName());
    }

    @Test
    void ambiguousMotionChannelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> source("""
                {"name":"first","children":[2],"extras":{"mineassaultMotionChannel":"weapon"}},
                {"name":"second","extras":{"mineassaultMotionChannel":"weapon"}},
                {"name":"pivot","extras":{"mineassaultMotionContact":"grip_right"}}
                """));
    }

    @Test
    void handChannelsMustBeIdentityChildrenOfTheWeaponChannel() {
        assertThrows(IllegalArgumentException.class, () -> source("""
                {"name":"weapon","children":[2],"extras":{"mineassaultMotionChannel":"weapon"}},
                {"name":"hand","extras":{"mineassaultMotionChannel":"hand_left"}},
                {"name":"pivot","extras":{"mineassaultMotionContact":"grip_right"}}
                """));
        assertThrows(IllegalArgumentException.class, () -> target("""
                {"name":"weapon","extras":{"mineassaultMotionTarget":"weapon"}},
                {"name":"hand","extras":{"mineassaultMotionTarget":"hand_left"}}
                """));
    }

    @Test
    void pivotContactIsRequiredAtTheWeaponOrigin() {
        assertThrows(IllegalArgumentException.class, () -> source("""
                {"name":"weapon","extras":{"mineassaultMotionChannel":"weapon"}}
                """));
        assertThrows(IllegalArgumentException.class, () -> source("""
                {"name":"weapon","children":[1],"extras":{"mineassaultMotionChannel":"weapon"}},
                {"name":"pivot","translation":[0,0,-0.1],"extras":{"mineassaultMotionContact":"grip_right"}}
                """));
    }

    @Test
    void unnormalizedOrV1MotionIsRejected() {
        JsonObject v1 = JsonParser.parseString("""
                {"extras":{"mineassaultMotionNormalization":{"canonicalFrame":"mineassault-v1"}},
                 "nodes":[{"name":"weapon","extras":{"mineassaultMotionChannel":"weapon"}}]}
                """).getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> MotionRig.read(v1, ModelFrames.read(v1)));
    }
}
