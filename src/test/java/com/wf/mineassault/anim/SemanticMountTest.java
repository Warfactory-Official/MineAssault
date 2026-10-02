package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelAnchors;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticMountTest {
    private static SemanticRig read(String json) {
        JsonObject gltf = JsonParser.parseString(json).getAsJsonObject();
        return SemanticRig.read(gltf, ModelAnchors.read(gltf));
    }

    private static SemanticRig rig(String role, float x, float y, float z) {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[{"name":"author_chosen_name","translation":[%s,%s,%s],
                "extras":{"mineassaultRole":"%s"}}]}
                """.formatted(x, y, z, role)).getAsJsonObject();
        return SemanticRig.read(gltf, ModelAnchors.read(gltf));
    }

    @Test
    void differentlyShapedMagazinesSeatAtOneGunSocket() {
        SemanticRig gun = rig("mag_socket", 0, -0.2F, -0.4F);
        SemanticRig shortMag = rig("mount", 0, 0.1F, 0);
        SemanticRig drum = rig("mount", 0.05F, 0.35F, 0.1F);
        assertTrue(SemanticMount.canSeat(gun, shortMag));
        assertTrue(SemanticMount.canSeat(gun, drum));
        assertFalse(SemanticMount.canSeat(null, drum));
        Matrix4f socket = new Matrix4f().translation(0.2F, -0.2F, -0.4F).rotateY(0.3F);
        for (SemanticRig magazine : new SemanticRig[]{shortMag, drum}) {
            Matrix4f placed = SemanticMount.seat(socket,
                    magazine.require(RigRole.MOUNT).referenceTransform(), new Matrix4f());
            Vector3f actual = placed.mul(magazine.require(RigRole.MOUNT).referenceTransform())
                    .getTranslation(new Vector3f());
            assertEquals(0.2F, actual.x, 1e-6F);
            assertEquals(-0.2F, actual.y, 1e-6F);
            assertEquals(-0.4F, actual.z, 1e-6F);
        }
        Matrix4f scaledMount = new Matrix4f().translation(0.05F, 0.35F, 0.1F).scale(0.5F);
        Matrix4f seated = SemanticMount.seat(socket, scaledMount, new Matrix4f(), new Matrix4f());
        assertTrue(seated.mul(scaledMount).equals(socket, 1e-6F), "authored frame scale stays in the interface");
    }

    @Test
    void fixedSlotAndRailInterfacesResolveAttachmentMountFrames() {
        SemanticRig parent = read("""
                {"nodes":[
                  {"name":"optic_socket","translation":[0.2,0.3,0.4],
                   "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"sight"}},
                  {"name":"rail_start","extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
                  {"name":"rail_end","translation":[0,0,-2],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}}]}
                """);
        SemanticRig attachment = rig("mount", 0.1F, 0, 0);
        Matrix4f socket = SemanticMount.socket(parent, "sight");
        assertEquals(0.2F, socket.m30(), 1e-6F);
        assertEquals(0.3F, socket.m31(), 1e-6F);
        Matrix4f mounted = SemanticMount.attach(socket, attachment.require(RigRole.MOUNT).referenceTransform(),
                new Matrix4f(), new Matrix4f());
        Vector3f mountOrigin = mounted.transformPosition(new Vector3f(0.1F, 0, 0));
        assertEquals(0.2F, mountOrigin.x, 1e-6F);
        assertEquals(0.3F, mountOrigin.y, 1e-6F);
        assertEquals(0.4F, mountOrigin.z, 1e-6F);

        var rail = parent.interfaceById("top");
        assertEquals(200, SemanticMount.railLengthMm(rail, 0.1F), 1e-5F);
        Matrix4f notch = SemanticMount.railFrame(rail, 50, 0.1F, new Matrix4f());
        assertEquals(-0.5F, notch.m32(), 1e-6F, "notch distance follows the physical rail span");
    }
}
