package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelAnchors;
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
        return SemanticRig.read(gltf, ModelAnchors.read(gltf));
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
}
