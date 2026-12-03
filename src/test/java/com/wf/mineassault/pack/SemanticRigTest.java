package com.wf.mineassault.pack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticRigTest {
    private static final String MODEL = """
            {"nodes":[
              {"name":"OriginalBodyName","translation":[2,0,0],"children":[1],
               "extras":{"mineassaultRole":"root"}},
              {"name":"BarrelEnd.007","translation":[0,1,-3],
               "extras":{"mineassaultRole":"muzzle"}}]}
            """;

    private static SemanticRig read(String json) {
        JsonObject gltf = JsonParser.parseString(json).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    @Test
    void selectorExtrasCarryAxisDetentsAndPaddles() {
        SemanticRig rig = read("""
                {"nodes":[{"name":"r","children":[1],"extras":{"mineassaultRole":"root"}},
                  {"name":"lever","extras":{"mineassaultRole":"selector","mineassaultSelectorAxis":[-2,0,0],
                   "mineassaultDetents":[0,25,50],"mineassaultPaddles":[[0.1,0.2,0.3]]}}]}
                """);
        SemanticRig.Selector sel = rig.selector();
        assertEquals(-1, sel.axis().x(), 1e-6F, "normalized");
        assertEquals(3, sel.detents().length);
        assertEquals(0.3F, sel.paddles().getFirst().z(), 1e-6F);
        assertThrows(IllegalArgumentException.class, () -> read("""
                {"nodes":[{"name":"r","extras":{"mineassaultRole":"root","mineassaultDetents":[0,25],
                  "mineassaultSelectorAxis":[1,0,0]}}]}
                """), "detents off the selector");
    }

    @Test
    void metadataBindsRolesToWorldFramesWithoutUsingNamesAsRoles() {
        JsonObject gltf = JsonParser.parseString(MODEL).getAsJsonObject();
        assertTrue(SemanticRig.hasMetadata(gltf));
        SemanticRig rig = read(MODEL);
        assertTrue(rig.has(RigRole.MUZZLE));
        assertFalse(rig.has(RigRole.BREECH));
        assertEquals("BarrelEnd.007", rig.require(RigRole.MUZZLE).gltfNodeName());
        assertEquals(2, rig.require(RigRole.MUZZLE).referenceTransform().m30(), 1e-6F);
        assertEquals(-3, rig.require(RigRole.MUZZLE).referenceTransform().m32(), 1e-6F);
        rig.require(RigRole.MUZZLE).referenceTransform().identity();
        assertEquals(-3, rig.require(RigRole.MUZZLE).referenceTransform().m32(), 1e-6F,
                "callers cannot mutate the stored frame");
        assertThrows(IllegalArgumentException.class, () -> rig.require(RigRole.BREECH));
    }

    @Test
    void malformedRoleMetadataIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> read(MODEL.replace("\"muzzle\"", "\"MUZZLE\"")));
        assertThrows(IllegalArgumentException.class,
                () -> read(MODEL.replace("\"muzzle\"", "\"unknown_role\"")));
        assertThrows(IllegalArgumentException.class,
                () -> read(MODEL.replace("\"muzzle\"", "\"root\"")));
        assertThrows(IllegalArgumentException.class,
                () -> read(MODEL.replace("\"BarrelEnd.007\"", "\"\"")));
        assertThrows(IllegalArgumentException.class,
                () -> read(MODEL.replace("\"translation\":[0,1,-3]", "\"scale\":[0,1,1]")));
    }

    @Test
    void interfacesAreIndexedSeparatelyAndKeepNodeHierarchy() {
        String json = """
                {"nodes":[
                  {"name":"optic_root","translation":[2,0,0],"children":[1,2]},
                  {"name":"eye_main","translation":[0,0,1],"extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"lens_main","translation":[0,0,-1],"mesh":0,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}},
                  {"name":"eye_side","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"side"}},
                  {"name":"lens_side","mesh":1,"translation":[0,0,-1],"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"side"}}]}
                """;
        JsonObject gltf = JsonParser.parseString(json).getAsJsonObject();
        var frames = ModelFrames.read(gltf);
        SemanticRig rig = SemanticRig.read(gltf, frames);

        assertFalse(rig.has(RigRole.SIGHT_EYE), "repeatable roles are addressed through interface IDs");
        assertEquals(2, rig.interfaces(RigRole.SIGHT_EYE).size());
        var eye = rig.interfaceById("main").require(RigRole.SIGHT_EYE);
        assertEquals(1, eye.nodeSlot());
        assertEquals(0, eye.parentSlot());
        assertEquals(0, eye.localTransform().m30(), 1e-6F);
        assertEquals(2, eye.referenceTransform().m30(), 1e-6F);
        assertEquals("lens_main", rig.interfaceById("main").require(RigRole.SIGHT_LENS).gltfNodeName());
    }

    @Test
    void interfaceIdsMustResolveUnambiguousRolePairs() {
        String broken = """
                {"nodes":[
                  {"name":"eye","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"optic"}},
                  {"name":"lens","mesh":0,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"optic"}},
                  {"name":"other_lens","mesh":1,"extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"optic"}}]}
                """;
        assertThrows(IllegalArgumentException.class, () -> read(broken));
    }
}
