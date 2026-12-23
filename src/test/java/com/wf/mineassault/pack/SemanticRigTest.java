package com.wf.mineassault.pack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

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
    void rotorNeedsItsBarrelCount() {
        String gltf = """
                {"nodes":[{"name":"r","children":[1],"extras":{"mineassaultRole":"root"}},
                  {"name":"b","extras":{"mineassaultRole":"%s"%s}}]}
                """;
        assertEquals(6, read(gltf.formatted("rotor", ",\"mineassaultBarrels\":6")).barrels());
        assertThrows(IllegalArgumentException.class, () -> read(gltf.formatted("rotor", "")));
        assertThrows(IllegalArgumentException.class, () -> read(gltf.formatted("rotor", ",\"mineassaultBarrels\":2.5")));
        assertThrows(IllegalArgumentException.class, () -> read(gltf.formatted("breech", ",\"mineassaultBarrels\":6")));
    }

    @Test
    void singleModeSelectorNeedsASafe() {
        String gltf = """
                {"nodes":[{"name":"r","children":[1],"extras":{"mineassaultRole":"root"}},
                  {"name":"lever","extras":{"mineassaultRole":"selector","mineassaultSelectorAxis":[1,0,0],
                   "mineassaultDetents":[0]%s}}]}
                """;
        assertEquals(-90, read(gltf.formatted(",\"mineassaultSafe\":-90")).selector().safe(), 1e-6F);
        assertThrows(IllegalArgumentException.class, () -> read(gltf.formatted("")));
    }

    @Test
    void safetyKeepsItsOwnPress() {
        SemanticRig rig = read("""
                {"nodes":[{"name":"r","children":[1,2],"extras":{"mineassaultRole":"root"}},
                  {"name":"m","extras":{"mineassaultRole":"mag_release","mineassaultPress":{"move":[1,0,0]}}},
                  {"name":"s","extras":{"mineassaultRole":"safety","mineassaultPress":{"turn":30,"axis":[0,0,2]}}}]}
                """);
        assertEquals(30, rig.safety().turn(), 1e-6F);
        assertEquals(1, rig.safety().axis().z(), 1e-6F);
        assertEquals(1, rig.press().move().x(), 1e-6F);
    }

    @Test
    void gateAndHeldRoundExtrasParseOnTheirRolesOnly() {
        SemanticRig rig = read("""
                {"nodes":[{"name":"r","children":[1,2],"extras":{"mineassaultRole":"root"}},
                  {"name":"g","extras":{"mineassaultRole":"load_gate","mineassaultLift":0.26,"mineassaultMouth":[0,-0.2,-1.2]}},
                  {"name":"h","extras":{"mineassaultRole":"held_round","mineassaultRoundBase":[0,0,0.3],
                   "mineassaultRoundNose":[0,0,-0.2],"mineassaultChamberRim":[0,0.1,0.4]}}]}
                """);
        assertEquals(0.26F, rig.gate().lift(), 1e-6F);
        assertEquals(-1.2F, rig.gate().mouth().z(), 1e-6F);
        assertEquals(0.3F, rig.heldRound().base().z(), 1e-6F);
        assertEquals(-0.2F, rig.heldRound().nose().z(), 1e-6F);
        assertEquals(0.4F, rig.heldRound().chamber().z(), 1e-6F);
        assertThrows(IllegalArgumentException.class, () -> read("""
                {"nodes":[{"name":"r","extras":{"mineassaultRole":"root","mineassaultLift":0.2,"mineassaultMouth":[0,0,0]}}]}
                """), "lift off the gate");
        assertThrows(IllegalArgumentException.class, () -> read("""
                {"nodes":[{"name":"g","extras":{"mineassaultRole":"load_gate","mineassaultLift":0.2}}]}
                """), "lift without its mouth");
        assertThrows(IllegalArgumentException.class, () -> read("""
                {"nodes":[{"name":"h","extras":{"mineassaultRole":"held_round","mineassaultRoundBase":[0,0,1]}}]}
                """), "rim without its tip");
    }

    @Test
    void chamberSeatAndExtractorAreRoles() {
        SemanticRig rig = read("""
                {"nodes":[{"name":"r","children":[1,2],"extras":{"mineassaultRole":"root"}},
                  {"name":"s","translation":[0,0.1,0.2],"extras":{"mineassaultRole":"chamber_seat"}},
                  {"name":"e","extras":{"mineassaultRole":"extractor"}}]}
                """);
        assertEquals("s", rig.require(RigRole.CHAMBER_SEAT).gltfNodeName());
        assertEquals("e", rig.require(RigRole.EXTRACTOR).gltfNodeName());
    }

    @Test
    void stopIsAPositiveMetreCapAbsentMeansNone() {
        SemanticRig rig = read("""
                {"nodes":[{"name":"r","children":[1],"extras":{"mineassaultRole":"root"}},
                  {"name":"p","extras":{"mineassaultRole":"pump","mineassaultStop":0.0408}}]}
                """);
        assertEquals(0.0408F, rig.stop(RigRole.PUMP), 1e-6F);
        assertEquals(Float.POSITIVE_INFINITY, rig.stop(RigRole.BOLT));
        assertThrows(IllegalArgumentException.class, () -> read("""
                {"nodes":[{"name":"p","extras":{"mineassaultRole":"pump","mineassaultStop":0}}]}
                """));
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
