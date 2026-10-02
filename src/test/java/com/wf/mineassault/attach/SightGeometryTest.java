package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SightGeometryTest {
    @Test
    void activeSightUsesSemanticChannelAndBoreFramesFromFittedTree() {
        var gunJson = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","extras":{"mineassaultRole":"root"}},
                  {"name":"breech","extras":{"mineassaultRole":"breech"}},
                  {"name":"muzzle","translation":[0,0,-10],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"sight_rear","translation":[0,1,1],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"sight_front","translation":[0,1,-8],"extras":{"mineassaultRole":"sight_front"}},
                  {"name":"rail_rear","translation":[0,2,0],
                   "extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
                  {"name":"rail_front","translation":[0,2,-2],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}}]}
                """).getAsJsonObject();
        var gunRig = SemanticRig.read(gunJson, ModelAnchors.read(gunJson));
        var gun = CARBINE.withAnchors(ModelAnchors.read(gunJson)).withSemanticRig(gunRig);

        var opticJson = JsonParser.parseString("""
                {"nodes":[
                  {"name":"optic_root","extras":{"mineassaultRole":"root"}},
                  {"name":"mount_frame","extras":{"mineassaultRole":"mount"}},
                  {"name":"eye_main","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"lens_main","translation":[0,0,-1],"mesh":0,
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}},
                  {"name":"eye_side","translation":[0.1,-0.05,0],"rotation":[0,0,-0.38268343,0.92387953],
                   "extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"side"}},
                  {"name":"lens_side","translation":[0,0,-1],"mesh":1,
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"side"}}]}
                """).getAsJsonObject();
        var opticRig = SemanticRig.read(opticJson, ModelAnchors.read(opticJson));
        AttachmentDef base = def("optic");
        AttachmentDef.Sight main = new AttachmentDef.Sight(List.of(6.5F), true, null, null,
                null, null, 0, List.of(100F, 300F), null, 60, 0xFFFFFF, 0, 0, "main");
        AttachmentDef.Sight side = new AttachmentDef.Sight(List.of(1F), true, null, null,
                null, null, 0, List.of(100F, 300F), null, 60, 0xFFFFFF, 0, 0, "side");
        AttachmentDef optic = new AttachmentDef(base.id(), base.display(), base.slot(), base.modifiers(), main,
                base.magnifier(), base.suppressor(), base.hideFlash(), base.massKg(), base.mountLength(), base.slots(),
                ModelAnchors.read(opticJson), List.of(side), opticRig);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount fitted = new Mount(Holder.direct(new AttachmentItem(optic)), 0, 0, Map.of());

        var active = SightGeometry.active(gun, state(Map.of(Slot.SIGHT, fitted)).withSight(1));

        assertEquals(100F, active.zeroRange());
        assertNotNull(active.eye());
        assertNotNull(active.lens());
        assertEquals(0, active.muzzle().m30(), 1e-6F);
        assertEquals(-10, active.muzzle().m32(), 1e-6F);
        assertEquals(1, active.boreDirection().length(), 1e-6F);
        assertEquals(45F, active.selection().cant(), 1e-3F);
        assertEquals("eye_side", optic.eyeNode(side));
        assertEquals("lens_side", optic.lensNode(side));
    }
}
