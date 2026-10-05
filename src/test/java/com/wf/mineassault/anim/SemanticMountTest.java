package com.wf.mineassault.anim;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelFrames;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticMountTest {
    private static SemanticRig read(String json) {
        JsonObject gltf = JsonParser.parseString(json).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static SemanticRig rig(String role, float x, float y, float z) {
        JsonObject gltf = JsonParser.parseString("""
                {"nodes":[{"name":"author_chosen_name","translation":[%s,%s,%s],
                "extras":{"mineassaultRole":"%s"}}]}
                """.formatted(x, y, z, role)).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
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
                    magazine.require(RigRole.MOUNT).referenceTransform(), 1, 1, new Matrix4f());
            Vector3f actual = placed.mul(magazine.require(RigRole.MOUNT).referenceTransform())
                    .getTranslation(new Vector3f());
            assertEquals(0.2F, actual.x, 1e-6F);
            assertEquals(-0.2F, actual.y, 1e-6F);
            assertEquals(-0.4F, actual.z, 1e-6F);
        }
        Matrix4f scaledMount = new Matrix4f().translation(0.05F, 0.35F, 0.1F).scale(0.5F);
        Matrix4f seated = SemanticMount.seat(socket, scaledMount, 1, 1, new Matrix4f(), new Matrix4f());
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
                1, 1, new Matrix4f(), new Matrix4f());
        Vector3f mountOrigin = mounted.transformPosition(new Vector3f(0.1F, 0, 0));
        assertEquals(0.2F, mountOrigin.x, 1e-6F);
        assertEquals(0.3F, mountOrigin.y, 1e-6F);
        assertEquals(0.4F, mountOrigin.z, 1e-6F);

        var rail = parent.interfaceById("top");
        assertEquals(200, SemanticMount.railLengthMm(rail, 0.1F), 1e-5F);
        Matrix4f notch = SemanticMount.railFrame(rail, 50, 0.1F, new Matrix4f());
        assertEquals(-0.5F, notch.m32(), 1e-6F, "notch distance follows the physical rail span");
    }

    @Test
    void seatAndAttachmentConvertChildUnitsIntoParentUnits() {
        Matrix4f parentSocket = new Matrix4f().translation(1, 2, 3);
        Matrix4f childMount = new Matrix4f().translation(1, 0, 0);
        Matrix4f childToParent = SemanticMount.attach(parentSocket, childMount,
                0.1F, 0.2F, new Matrix4f(), new Matrix4f());

        Vector3f seatedMount = childToParent.transformPosition(new Vector3f(1, 0, 0));
        Vector3f childPointInParent = childToParent.transformPosition(new Vector3f(2, 0, 0));

        assertEquals(1, seatedMount.x, 1e-6F);
        assertEquals(2, seatedMount.y, 1e-6F);
        assertEquals(3, seatedMount.z, 1e-6F);
        assertEquals(0.2F, (childPointInParent.x - seatedMount.x) * 0.1F, 1e-6F,
                "one child model unit keeps its 0.2 m physical length in parent units");
        assertThrows(IllegalArgumentException.class,
                () -> SemanticMount.seat(parentSocket, childMount, 0, 0.2F, new Matrix4f()));
    }

    @Test
    void nestedAttachmentsAccumulateUnitConversions() {
        Matrix4f gunSocket = new Matrix4f().translation(1, 0, 0);
        Matrix4f intermediateMount = new Matrix4f().translation(0.5F, 0, 0);
        Matrix4f intermediateToGun = SemanticMount.attach(gunSocket, intermediateMount,
                0.1F, 0.2F, new Matrix4f(), new Matrix4f());

        Vector3f intermediateMountInGun = intermediateToGun.transformPosition(new Vector3f(0.5F, 0, 0));
        Matrix4f nestedSocket = new Matrix4f().translation(0, 0, -1);
        Matrix4f nestedMount = new Matrix4f().translation(0, 1, 0);
        Matrix4f nestedToIntermediate = SemanticMount.attach(nestedSocket, nestedMount,
                0.2F, 0.05F, new Matrix4f(), new Matrix4f());
        Matrix4f nestedToGun = intermediateToGun.mul(nestedToIntermediate);
        Vector3f nestedMountInGun = nestedToGun.transformPosition(new Vector3f(0, 1, 0));

        assertEquals(1, intermediateMountInGun.x, 1e-6F);
        assertEquals(0, intermediateMountInGun.y, 1e-6F);
        assertEquals(0, intermediateMountInGun.z, 1e-6F);
        assertEquals(0, nestedMountInGun.x, 1e-6F);
        assertEquals(0, nestedMountInGun.y, 1e-6F);
        assertEquals(-2, nestedMountInGun.z, 1e-6F);
        assertEquals(-0.2F, nestedMountInGun.z * 0.1F, 1e-6F);
    }
}
