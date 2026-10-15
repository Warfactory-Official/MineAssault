package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.fire.Zeroing;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SightGeometryTest {
    @Test
    void activeSightUsesSemanticChannelAndBoreFramesFromFittedTree() {
        var gunJson = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","children":[1,2,3,4,5,6,7,8,9],"extras":{"mineassaultRole":"root"}},
                  {"name":"breech","extras":{"mineassaultRole":"breech"}},
                  {"name":"muzzle","translation":[0,0,-10],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"sight_rear","translation":[0,1,1],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"sight_front","translation":[0,1,-8],"extras":{"mineassaultRole":"sight_front"}},
                  {"name":"rail_rear","translation":[0,2,0],
                   "extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
                  {"name":"rail_front","translation":[0,2,-2],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}},
                  {"name":"cheek","translation":[0,0.8,0.5],"extras":{"mineassaultRole":"cheek"}},
                  {"name":"butt","translation":[0,0,2],"extras":{"mineassaultRole":"butt"}},
                  {"name":"barrel_socket","translation":[0.2,0,0],
                   "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"barrel"}}]}
                """).getAsJsonObject();
        var gunRig = SemanticRig.read(gunJson, ModelFrames.read(gunJson));
        var gun = CARBINE.withSemanticRig(gunRig);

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
        var opticRig = SemanticRig.read(opticJson, ModelFrames.read(opticJson));
        AttachmentDef base = def("optic");
        AttachmentDef.Sight main = new AttachmentDef.Sight(List.of(6.5F), true, null, null, List.of(100F, 300F), null,
                60, 0xFFFFFF, 0, 0, "main", 0);
        AttachmentDef.Sight side = new AttachmentDef.Sight(List.of(1F), true, null, null, List.of(100F, 300F), null,
                60, 0xFFFFFF, 0, 0, "side", 0);
        AttachmentDef optic = new AttachmentDef(base.id(), base.display(), base.slot(), base.modifiers(), main,
                base.magnifier(), base.suppressor(), base.hideFlash(), base.massKg(), base.rear(), base.slots(),
                List.of(side), opticRig, null, false, null, List.of(), null, null, null);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount fitted = new Mount(Holder.direct(new AttachmentItem(optic)), 0, 1, Map.of());

        var active = SightGeometry.active(gun, state(Map.of(Slot.SIGHT, fitted)).withSight(1));

        assertEquals(300F, active.zeroRange(), "the selected optic channel keeps the fitted zero index");
        assertNotNull(active.eye());
        assertNotNull(active.lens());
        assertEquals(0, active.breech().m30(), 1e-6F);
        assertEquals(-10, active.muzzle().m32(), 1e-6F);
        assertEquals(0.8F, active.cheek().m31(), 1e-6F);
        assertEquals(2, active.butt().m32(), 1e-6F);
        assertEquals(1, active.boreDirection().length(), 1e-6F);
        assertEquals(45F, active.selection().cant(), 1e-3F);
        assertTrue(Math.abs(active.selection().boreX()) + Math.abs(active.selection().boreY()) > 1e-3F,
                "the offset side channel uses its own eye position and orientation");
        assertEquals("eye_side", optic.eyeNode(side));
        assertEquals("lens_side", optic.lensNode(side));

        var launch = Zeroing.solve(new Vec3(0, 0, -1), active.selection().boreX() / 1000.0,
                active.selection().boreY() / 1000.0, active.zeroRange(),
                Zeroing.Flight.unpowered(45, v -> 0.99, 9.8 / 400));
        assertEquals(active.selection().boreX() / 1000.0, launch.origin().x, 1e-9);
        assertEquals(active.selection().boreY() / 1000.0, launch.origin().y, 1e-9);
        assertEquals(1, launch.dir().length(), 1e-12);
    }

    @Test
    void canonicalSightGeometryUsesTheFittedSuppressorExit() {
        var gunJson = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","children":[1,2,3,4,5],"extras":{"mineassaultRole":"root"}},
                  {"name":"breech","extras":{"mineassaultRole":"breech"}},
                  {"name":"muzzle","translation":[0,0,-4],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"sight_rear","translation":[0,1,1],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"sight_front","translation":[0,1,-8],"extras":{"mineassaultRole":"sight_front"}},
                  {"name":"barrel_socket","translation":[0.2,0,0],
                   "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"barrel"}}]}
                """).getAsJsonObject();
        var gun = CARBINE.withSemanticRig(SemanticRig.read(gunJson, ModelFrames.read(gunJson)));
        AttachmentDef base = def("suppressor");
        var suppressorJson = JsonParser.parseString("""
                {"nodes":[
                  {"name":"mount","translation":[0.1,0,0],"extras":{"mineassaultRole":"mount"}},
                  {"name":"exit","translation":[0.1,0,-1],"extras":{"mineassaultRole":"muzzle"}}]}
                """).getAsJsonObject();
        AttachmentDef suppressor = base.withSemanticRig(SemanticRig.read(suppressorJson,
                ModelFrames.read(suppressorJson)));
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount fitted = new Mount(Holder.direct(new AttachmentItem(suppressor)), 0, 0, Map.of());

        SightGeometry geometry = SightGeometry.active(gun, state(Map.of(Slot.BARREL, fitted)));

        assertEquals(0.2F, geometry.muzzle().m30(), 1e-6F);
        assertEquals(-suppressor.metresPerUnit(0) / gun.metresPerUnit(), geometry.muzzle().m32(), 1e-6F);
        assertEquals(0.2F / (float) Math.sqrt(1.04F), geometry.boreDirection().x, 1e-6F);
    }
}
