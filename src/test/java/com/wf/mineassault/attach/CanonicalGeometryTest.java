package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Guns as the loader produces them: semantic rig, no legacy anchors. */
class CanonicalGeometryTest {
    private static SemanticRig rig(String json) {
        var gltf = JsonParser.parseString(json).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    private static final GunDef GUN = CARBINE.withSemanticRig(rig("""
            {"nodes":[
              {"name":"root","children":[1,2,3,4,5],"extras":{"mineassaultRole":"root"}},
              {"name":"breech","extras":{"mineassaultRole":"breech"}},
              {"name":"muzzle","translation":[0,0,-10],"extras":{"mineassaultRole":"muzzle"}},
              {"name":"rear","translation":[0,1,1],"extras":{"mineassaultRole":"sight_rear"}},
              {"name":"front","translation":[0,1,-8],"extras":{"mineassaultRole":"sight_front"}},
              {"name":"barrel_socket","translation":[0.2,0,0],
               "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"barrel"}}]}
            """));

    /** {@code scale}: display.thirdPerson scale => model metres-per-unit relative to the gun's. */
    private static AttachmentDef scaled(AttachmentDef base, SemanticRig rig, float scale,
                                        Map<Slot, GunDef.SlotDef> slots) {
        Display d = base.display();
        Transform third = new Transform(new Vector3f(), new Vector3f(), new Vector3f(scale, scale, scale));
        return new AttachmentDef(base.id(), new Display(d.model(), d.skins(), d.gui(), d.ground(), d.frame(), third),
                base.slot(), base.modifiers(), base.sight(), base.magnifier(), base.suppressor(), base.hideFlash(),
                base.massKg(), base.rear(), slots, List.of(), rig, null, false, null, List.of(), null, null, null);
    }

    private static Mount mount(AttachmentDef def, Map<Slot, Mount> children) {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return new Mount(Holder.direct(new AttachmentItem(def)), 0, 0, children);
    }

    @Test
    void canonicalIronSightBoreComesFromTheRoleFrames() {
        Sights.Sight iron = Sights.list(GUN, state(Map.of())).getFirst();
        assertNull(iron.path());
        assertNotNull(iron.eyeFrame());
        assertEquals(0, iron.boreX(), 1e-4F);
        assertEquals(-1000 * GUN.metresPerUnit(), iron.boreY(), 1e-3F, "bore one model unit under the iron line");
        assertEquals(1000 * GUN.metresPerUnit(), iron.heightOverBore(), 1e-3F, "sight flex gain uses the frames");
    }

    @Test
    void suppressorNestedOnAReplacementBarrelIsTheExitWithEachUnitRatio() {
        SemanticRig barrelRig = rig("""
                {"nodes":[
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"exit","translation":[0,0,-2],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"thread","translation":[0,0,-3],
                   "extras":{"mineassaultRole":"mount_socket","mineassaultInterface":"barrel"}}]}
                """);
        SemanticRig suppressorRig = rig("""
                {"nodes":[
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"exit","translation":[0,0,-1],"extras":{"mineassaultRole":"muzzle"}}]}
                """);
        AttachmentDef suppressor = scaled(def("suppressor"), suppressorRig, 0.5F, Map.of());
        GunDef.SlotDef thread = new GunDef.SlotDef(List.of(suppressor.id()), null, Map.of(), null);
        AttachmentDef barrel = scaled(def("suppressor"), barrelRig, 2, Map.of(Slot.BARREL, thread));
        Map<Slot, Mount> tree = Map.of(Slot.BARREL, mount(barrel, Map.of(Slot.BARREL, mount(suppressor, Map.of()))));

        assertEquals(List.of(Slot.BARREL, Slot.BARREL), SemanticMount.muzzlePath(GUN, tree));
        float rb = barrel.metresPerUnit(0) / GUN.metresPerUnit();
        float rs = suppressor.metresPerUnit(0) / barrel.metresPerUnit(0);
        Vector3f exit = SemanticMount.effectiveMuzzle(GUN, tree, new Matrix4f()).getTranslation(new Vector3f());
        assertEquals(0.2F, exit.x, 1e-5F);
        assertEquals(rb * (-3 - rs), exit.z, 1e-5F, "gun socket * S(rb) * barrel thread * S(rs) * suppressor exit");
        assertEquals(exit.z, SightGeometry.active(GUN, state(tree)).muzzle().m32(), 1e-5F);

        Map<Slot, Mount> bare = Map.of(Slot.BARREL, mount(barrel, Map.of()));
        assertEquals(List.of(Slot.BARREL), SemanticMount.muzzlePath(GUN, bare));
        assertEquals(-2 * rb, SemanticMount.effectiveMuzzle(GUN, bare, new Matrix4f()).m32(), 1e-5F);
    }
}
