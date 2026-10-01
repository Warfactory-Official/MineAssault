package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.state;
import static com.wf.mineassault.attach.FitTest.def;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AnchorSightGeometryTest {
    private static ModelAnchors anchors(String nodes) {
        return ModelAnchors.read(JsonParser.parseString("{\"nodes\":[" + nodes + "]}").getAsJsonObject());
    }

    private static final ModelAnchors GUN = anchors("""
            {"name":"root","translation":[10,0,0],"children":[1,2,3,4,5,6]},
            {"name":"socket_breech"},
            {"name":"socket_muzzle","translation":[0,0,-10]},
            {"name":"sight_rear","translation":[0,1,2]},
            {"name":"sight_front","translation":[0,1,-8]},
            {"name":"rail_rear","translation":[0,2,0]},
            {"name":"rail_front","translation":[0,2,-2]}
            """);

    @Test
    void parentTransformsAndIronHeightReachTheCommonZeroingPath() {
        assertEquals(10, GUN.point("socket_breech").x, 1e-6);
        float[] bore = AnchorSightGeometry.iron(CARBINE.withAnchors(GUN));
        assertEquals(0, bore[0], 1e-4);
        assertEquals(-93.75F, bore[1], 1e-4, "one model unit at the converted gun scale");
        Matrix4f line = ModelAnchors.lineFrame(new Matrix4f().translation(0, 1, 2),
                new Matrix4f().translation(1, 1, -8), new Matrix4f());
        Vector3f forward = line.transformDirection(new Vector3f(0, 0, -1));
        assertEquals(1 / (float) Math.sqrt(101), forward.x, 1e-5,
                "front position supplies direction even when the rear node has no rotation");
    }

    @Test
    void mountedEyeFrameDeterminesHeightWithoutDeclaredMillimetres() {
        ModelAnchors sight = anchors("""
                {"name":"mount_base","translation":[0,0.5,0]},
                {"name":"sight_eye","translation":[0,0.5,1]},
                {"name":"sight_lens","translation":[0,0,-1]}
                """);
        float[] bore = AnchorSightGeometry.mounted(CARBINE.withAnchors(GUN), sight,
                new Matrix4f().translation(10, 2, 0).mul(sight.require("mount_base").invertAffine()));
        assertEquals(0, bore[0], 1e-4);
        assertEquals(-187.5F, bore[1], 1e-4);
        AttachmentDef optic = def("optic").withAnchors(sight);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount fitted = new Mount(Holder.direct(new AttachmentItem(optic)), 0, 0, java.util.Map.of());
        Sights.Sight active = Sights.list(CARBINE.withAnchors(GUN), state(java.util.Map.of(Slot.SIGHT, fitted)))
                .getFirst();
        assertEquals(-187.5F, active.boreY(), 1e-4, "mount_base is seated on the rail before sight_eye is read");
        ModelAnchors canted = anchors("""
                {"name":"sight_eye","rotation":[0,0,0.70710678,0.70710678]}
                """);
        float[] rolled = AnchorSightGeometry.mounted(CARBINE.withAnchors(GUN), canted,
                new Matrix4f().translation(10, 2, 0));
        assertEquals(-187.5F, rolled[0], 1e-3, "orientation rotates the bore offset into sight right");
        assertEquals(0, rolled[1], 1e-3);
    }

    @Test
    void malformedFramesAreRefused() {
        ModelAnchors matrix = anchors("""
                {"name":"mount_base","matrix":[1,0,0,0,0,1,0,0,0,0,1,0,1,2,3,1]}
                """);
        assertEquals(2, matrix.point("mount_base").y, 1e-6, "glTF column-major matrix translation");
        assertThrows(IllegalArgumentException.class, () -> anchors("""
                {"name":"socket_muzzle","mesh":0}
                """));
        assertThrows(IllegalArgumentException.class, () -> anchors("""
                {"name":"a","children":[1]}, {"name":"b","children":[0]}
                """));
        assertThrows(IllegalArgumentException.class, () -> anchors("""
                {"name":"a"}, {"name":"a"}
                """));
    }
}
