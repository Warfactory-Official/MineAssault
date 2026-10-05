package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SightFramesTest {
    private static ModelFrames frames(String nodes) {
        return ModelFrames.read(JsonParser.parseString("{\"nodes\":[" + nodes + "]}").getAsJsonObject());
    }

    private static SemanticRig rig(String nodes) {
        var gltf = JsonParser.parseString("{\"nodes\":[" + nodes + "]}").getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static final GunDef GUN = CARBINE.withSemanticRig(rig("""
            {"name":"root","translation":[10,0,0],"children":[1,2,3,4,5,6],"extras":{"mineassaultRole":"root"}},
            {"name":"breech","extras":{"mineassaultRole":"breech"}},
            {"name":"muzzle","translation":[0,0,-10],"extras":{"mineassaultRole":"muzzle"}},
            {"name":"rear","translation":[0,1,2],"extras":{"mineassaultRole":"sight_rear"}},
            {"name":"front","translation":[0,1,-8],"extras":{"mineassaultRole":"sight_front"}},
            {"name":"rail_start","translation":[0,2,0],
             "extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
            {"name":"rail_end","translation":[0,2,-2],
             "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}}
            """));

    @Test
    void parentTransformsAndIronHeightReachTheCommonZeroingPath() {
        float[] bore = SightFrames.iron(GUN);
        assertEquals(0, bore[0], 1e-4);
        assertEquals(-93.75F, bore[1], 1e-4, "one model unit at the converted gun scale");
        Matrix4f line = ModelFrames.lineFrame(new Matrix4f().translation(0, 1, 2),
                new Matrix4f().translation(1, 1, -8), new Matrix4f());
        Vector3f forward = line.transformDirection(new Vector3f(0, 0, -1));
        assertEquals(1 / (float) Math.sqrt(101), forward.x, 1e-5,
                "front position supplies direction even when the rear node has no rotation");
    }

    @Test
    void mountedEyeFrameDeterminesHeightWithoutDeclaredMillimetres() {
        AttachmentDef optic = def("optic").withSemanticRig(rig("""
                {"name":"root","children":[1,2,3],"extras":{"mineassaultRole":"root"}},
                {"name":"mount","translation":[0,0.5,0],"extras":{"mineassaultRole":"mount"}},
                {"name":"eye","translation":[0,0.5,1],
                 "extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                {"name":"lens","translation":[0,0,-1],
                 "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}}
                """));
        assertEquals(GUN.metresPerUnit(), optic.metresPerUnit(GUN.metresPerUnit()), 1e-9F, "fixture ratio 1");
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount fitted = new Mount(Holder.direct(new AttachmentItem(optic)), 0, 0, Map.of());
        Sights.Sight active = Sights.list(GUN, state(Map.of(Slot.SIGHT, fitted))).getFirst();
        assertEquals(-187.5F, active.boreY(), 1e-3, "MOUNT seated on the rail before SIGHT_EYE is read");
        float[] rolled = SightFrames.offset(GUN, new Matrix4f().translation(10, 2, 1).rotateZ((float) Math.PI / 2));
        assertEquals(-187.5F, rolled[0], 1e-3, "orientation rotates the bore offset into sight right");
        assertEquals(0, rolled[1], 1e-3);
    }

    @Test
    void malformedFramesAreRefused() {
        ModelFrames matrix = frames("""
                {"name":"m","matrix":[1,0,0,0,0,1,0,0,0,0,1,0,1,2,3,1]}
                """);
        assertEquals(2, matrix.node(0).reference().m31(), 1e-6, "glTF column-major matrix translation");
        assertThrows(IllegalArgumentException.class, () -> frames("""
                {"name":"a","children":[1]}, {"name":"b","children":[0]}
                """));
        assertThrows(IllegalArgumentException.class, () -> frames("""
                {"name":"a"}, {"name":"a"}
                """));
    }
}
