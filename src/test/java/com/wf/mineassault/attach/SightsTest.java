package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.RigValidator;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Carbine: irons 60 mm, rail 50 mm; optic sight 40 + piggy slot 55; rmr 20; offset mount slot 30 mm at 45 deg. */
class SightsTest {
    static final float E = 1e-3F;

    static void bore(Sights.Sight s, double x, double y) {
        assertEquals(x, s.boreX(), E, "boreX");
        assertEquals(y, s.boreY(), E, "boreY");
    }

    @Test
    void ironOnlyWithoutTopSight() {
        List<Sights.Sight> l = Sights.list(CARBINE, state(Map.of()));
        assertEquals(2, l.size(), "irons + canted point");
        assertNull(l.getFirst().path());
        bore(l.getFirst(), 0, -60);
        assertEquals(100, l.getFirst().zeroRange());
        Sights.Sight canted = l.get(1);
        assertTrue(canted.canted());
        assertEquals(Sights.CANT_DEG, canted.cant());
        assertEquals(1, canted.zoom(), "no magnification");
        bore(canted, 0, -(60 + Sights.CANT_LIFT_MM));
        Map<Slot, Mount> optic = Map.of(Slot.SIGHT, at("optic", 0, Map.of()));
        assertEquals(List.of(Slot.SIGHT), Sights.list(CARBINE, state(optic)).getFirst().path(), "optic hides irons");
    }

    /** Irons beside the bore clear a fitted optic: kept, after it. */
    @Test
    void offsetIronsFollowTheOptic() {
        Map<Slot, Mount> optic = Map.of(Slot.SIGHT, at("optic", 0, Map.of()));
        List<Sights.Sight> offset = Sights.list(CARBINE.withSemanticRig(ironsRig(Sights.OFFSET_IRONS_MM + 1)), state(optic));
        assertEquals(3, offset.size(), "optic, irons, canted point");
        assertEquals(List.of(Slot.SIGHT), offset.getFirst().path());
        assertEquals(Sights.Kind.IRON, offset.get(1).kind());
        assertEquals(Sights.OFFSET_IRONS_MM + 1, Math.abs(offset.get(1).boreX()), E);
        List<Sights.Sight> near = Sights.list(CARBINE.withSemanticRig(ironsRig(Sights.OFFSET_IRONS_MM - 1)), state(optic));
        assertTrue(near.stream().noneMatch(x -> x.kind() == Sights.Kind.IRON));
        assertEquals(Sights.Kind.IRON, Sights.list(CARBINE.withSemanticRig(ironsRig(Sights.OFFSET_IRONS_MM + 1)),
                state(Map.of())).getFirst().kind(), "no optic: first");
    }

    /** Bore on z; irons 60 mm up, {@code xMm} beside it; top rail 200 mm long, 50 mm up. */
    private static SemanticRig ironsRig(float xMm) {
        float u = 1 / (CARBINE.metresPerUnit() * 1000);
        var gltf = JsonParser.parseString("""
                {"nodes":[
                  {"name":"breech","extras":{"mineassaultRole":"breech"}},
                  {"name":"muzzle","translation":[0,0,%2$s],"extras":{"mineassaultRole":"muzzle"}},
                  {"name":"sight_rear","translation":[%1$s,%3$s,0],"extras":{"mineassaultRole":"sight_rear"}},
                  {"name":"sight_front","translation":[%1$s,%3$s,%2$s],"extras":{"mineassaultRole":"sight_front"}},
                  {"name":"rail_start","translation":[0,%4$s,0],
                   "extras":{"mineassaultRole":"rail_start","mineassaultInterface":"top"}},
                  {"name":"rail_end","translation":[0,%4$s,%5$s],
                   "extras":{"mineassaultRole":"rail_end","mineassaultInterface":"top"}}]}
                """.formatted(xMm * u, -400 * u, 60 * u, 50 * u, -200 * u)).getAsJsonObject();
        return SemanticRig.read(gltf, ModelFrames.read(gltf));
    }

    @Test
    void piggybackStacksHeights() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))));
        List<Sights.Sight> l = Sights.list(CARBINE, state(t));
        assertEquals(3, l.size(), "scope, top mini sight, canted point");
        assertTrue(l.get(2).canted());
        bore(l.get(0), 0, -(50 + 40));
        bore(l.get(1), 0, -(50 + 55 + 20));
        assertEquals(List.of(Slot.SIGHT, Slot.SIGHT), l.get(1).path());
        assertEquals(4, l.get(0).zoom());
    }

    /** Offset mount: slot base 30 mm along 45 deg, rmr 20 mm along it; bore seen from the rolled sight. */
    @Test
    void cantedSightRollsTheBoreOffset() {
        Map<Slot, Mount> t = Map.of(Slot.MOUNT, at("offset_mount", 10, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))));
        List<Sights.Sight> l = Sights.list(CARBINE, state(t));
        assertEquals(2, l.size(), "irons + canted");
        Sights.Sight c = l.get(1);
        assertEquals(45, c.cant(), E);
        double r = Math.toRadians(45);
        double gx = 50 * Math.sin(r), gy = 50 + 50 * Math.cos(r);
        bore(c, -gx * Math.cos(r) + gy * Math.sin(r), -gx * Math.sin(r) - gy * Math.cos(r));
        assertEquals(Math.hypot(gx, gy), c.heightOverBore(), E);
    }

    @Test
    void magnifierMultipliesUprightTopSightOnly() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("rmr", 0, Map.of()), Slot.MAGNIFIER, at("magnifier", 5, Map.of()),
                Slot.MOUNT, at("offset_mount", 12, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))));
        GunState s = state(t);
        assertEquals(List.of(1F, 1F), Sights.list(CARBINE, s).stream().map(Sights.Sight::zoom).toList(), "down");
        assertEquals(List.of(3F, 1F), Sights.list(CARBINE, s.withMagnifier(true)).stream().map(Sights.Sight::zoom)
                .toList(), "up: top sight x3, canted untouched");
    }

    /** Sight + magnifier on a mount-kind riser: sight replaces the irons, magnifier multiplies it. */
    @Test
    void sightOnAnAdapterIsTheMainSight() {
        Map<Slot, Mount> t = Map.of(Slot.MOUNT, at("riser", 0, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()),
                Slot.MAGNIFIER, at("magnifier", 1, Map.of()))));
        GunState s = state(t);
        List<Sights.Sight> l = Sights.list(CARBINE, s);
        assertEquals(List.of(Slot.MOUNT, Slot.SIGHT), l.getFirst().path(), "no irons");
        assertEquals(1F, l.getFirst().zoom());
        assertEquals(3F, Sights.list(CARBINE, s.withMagnifier(true)).getFirst().zoom());
    }

    /** PiP: world keeps the gun's ADS zoom (magnification lives in the picture), raised magnifier not applied. */
    @Test
    void pipSightKeepsGunZoom() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("pip_scope", 0, Map.of()), Slot.MAGNIFIER,
                at("magnifier", 9, Map.of()));
        GunState s = state(t).withMagnifier(true);
        Sights.Sight pip = Sights.list(CARBINE, s).getFirst();
        assertEquals(true, pip.pip());
        assertEquals(CARBINE.ads().zoom(), pip.zoom());
    }

    /** Sight-slot attachment without {@code sight} and no mounted sight below it => irons, never an empty list. */
    @Test
    void sightlessTopMountKeepsIrons() {
        AttachmentDef o = def("optic");
        AttachmentDef riser = new AttachmentDef(o.id(), o.display(), o.slot(), o.modifiers(), null, null, false, false,
                o.massKg(), o.rear(), o.slots(), List.of(), o.semanticRig(), null, false, null, List.of(), null, null, null);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, new Mount(Holder.direct(new AttachmentItem(riser)), 0, 0, Map.of()));
        GunState s = state(t).withSight(3);
        assertNull(Sights.active(CARBINE, s).path());
        Map<Slot, Mount> piggy = Map.of(Slot.SIGHT, new Mount(Holder.direct(new AttachmentItem(riser)), 0, 0,
                Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))));
        assertEquals(List.of(Slot.SIGHT, Slot.SIGHT), Sights.list(CARBINE, state(piggy)).getFirst().path(),
                "a sight below the riser still hides irons");
    }

    @Test
    void activeOutOfRangeFallsBack() {
        GunState s = state(Map.of()).withSight(5);
        assertNull(Sights.active(CARBINE, s).path());
    }

    /**
     * Integrated magnifier: down => main only; up => magnifier channel only, its eye / lens hinged 90 deg about z
     * through (1, 0, 0) onto the main line.
     */
    @Test
    void integratedMagnifierSwapsChannelOnTheHingedLine() {
        AttachmentDef base = def("optic");
        AttachmentDef.Sight main = new AttachmentDef.Sight(List.of(1F), false, null, null, List.of(100F), null, 60,
                0xFFFFFF, 0, 0, "main", 0);
        AttachmentDef.Sight magnified = new AttachmentDef.Sight(List.of(3F), true, null, null, List.of(100F), null, 60,
                0xFFFFFF, 0, 0, "magnifier", 0);
        var json = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","children":[1,2,3,4,5],"extras":{"mineassaultRole":"root"}},
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"main_eye","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"main_lens","translation":[0,0,-1],
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}},
                  {"name":"mag","translation":[1,0,0],"children":[6,7],"extras":{"mineassaultRole":"magnifier"}},
                  {"name":"mag_up","translation":[1,0,0],"rotation":[0,0,0.70710678,0.70710678],
                   "extras":{"mineassaultRole":"magnifier_up"}},
                  {"name":"mag_eye","translation":[0,1,0],"rotation":[0,0,-0.70710678,0.70710678],
                   "extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"magnifier"}},
                  {"name":"mag_lens","translation":[0,1,-1],"rotation":[0,0,-0.70710678,0.70710678],
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"magnifier"}}]}
                """).getAsJsonObject();
        SemanticRig rig = SemanticRig.read(json, ModelFrames.read(json));
        AttachmentDef holo = new AttachmentDef(base.id(), base.display(), base.slot(), base.modifiers(), main,
                new AttachmentDef.Magnifier(1, Transform.IDENTITY, "magnifier"), false, false, base.massKg(),
                base.rear(), base.slots(), List.of(magnified), rig, null, false, null, List.of(), null, null, null);
        assertTrue(RigValidator.attachment(holo, rig).stream().noneMatch(e -> e.contains("magnifier")));
        assertTrue(RigValidator.attachment(holo, base.semanticRig()).stream()
                .anyMatch(e -> e.contains("missing semantic role magnifier")), "no hinge in the model");
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        GunState s = state(Map.of(Slot.SIGHT, new Mount(Holder.direct(new AttachmentItem(holo)), 0, 0, Map.of())));
        assertTrue(Sights.magnifiable(s));
        List<Sights.Sight> down = Sights.list(CARBINE, s), up = Sights.list(CARBINE, s.withMagnifier(true));
        assertEquals(List.of(0, Sights.CANTED), down.stream().map(Sights.Sight::channel).toList());
        assertEquals(List.of(1, Sights.CANTED), up.stream().map(Sights.Sight::channel).toList());
        assertTrue(up.getFirst().pip());
        assertEquals(CARBINE.ads().zoom(), up.getFirst().zoom());
        assertTrue(up.getFirst().eyeFrame().equals(down.getFirst().eyeFrame(), E), "raised eye = main eye");
        assertTrue(up.getFirst().lensFrame().equals(down.getFirst().lensFrame(), E), "raised lens on the main line");
        assertEquals(down.getFirst().boreY(), up.getFirst().boreY(), E);
    }

    @Test
    void oneScopeOffersMainAndModelCantedSideChannel() {
        AttachmentDef base = def("optic");
        AttachmentDef.Sight main = new AttachmentDef.Sight(List.of(6.5F), true, null, null, List.of(100F), null, 60,
                0xFFFFFF, 0, 0, "main", 0);
        AttachmentDef.Sight side = new AttachmentDef.Sight(List.of(1F), false, null, null, List.of(100F), null, 60,
                0xFFFFFF, 0.1F, -0.05F, "side", 0);
        var json = JsonParser.parseString("""
                {"nodes":[
                  {"name":"root","children":[1,2,3,4,5],"extras":{"mineassaultRole":"root"}},
                  {"name":"mount","extras":{"mineassaultRole":"mount"}},
                  {"name":"main_eye","extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"main"}},
                  {"name":"main_lens","translation":[0,0,-1],
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"main"}},
                  {"name":"side_eye","translation":[0.1,-0.05,0],"rotation":[0,0,-0.38268343,0.92387953],
                   "extras":{"mineassaultRole":"sight_eye","mineassaultInterface":"side"}},
                  {"name":"side_lens","translation":[0.1,-0.05,-1],
                   "extras":{"mineassaultRole":"sight_lens","mineassaultInterface":"side"}}]}
                """).getAsJsonObject();
        AttachmentDef scope = new AttachmentDef(base.id(), base.display(), base.slot(), base.modifiers(), main,
                base.magnifier(), base.suppressor(), base.hideFlash(), base.massKg(), base.rear(), base.slots(),
                List.of(side), SemanticRig.read(json, ModelFrames.read(json)), null, false, null, List.of(), null, null, null);
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount mounted = new Mount(Holder.direct(new AttachmentItem(scope)), 0, 0, Map.of());
        List<Sights.Sight> sights = Sights.list(CARBINE, state(Map.of(Slot.SIGHT, mounted)));
        assertEquals(2, sights.size());
        assertEquals(0, sights.get(0).channel());
        assertEquals(1, sights.get(1).channel());
        assertEquals(true, sights.get(0).pip());
        assertEquals(false, sights.get(1).pip());
        assertEquals(45, sights.get(1).cant(), E);
        assertEquals(0.1F, sights.get(1).misalignmentYaw());
        assertEquals(-0.05F, sights.get(1).misalignmentPitch());
        assertEquals(List.of(Slot.SIGHT), sights.get(1).path());
    }
}
