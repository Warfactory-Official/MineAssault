package com.wf.mineassault.attach;

import com.google.gson.JsonParser;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.ModelAnchors;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.at;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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
        assertEquals(1, l.size());
        assertNull(l.getFirst().path());
        bore(l.getFirst(), 0, -60);
        assertEquals(100, l.getFirst().zeroRange());
        Map<Slot, Mount> optic = Map.of(Slot.SIGHT, at("optic", 0, Map.of()));
        assertEquals(List.of(Slot.SIGHT), Sights.list(CARBINE, state(optic)).getFirst().path(), "optic hides irons");
    }

    @Test
    void piggybackStacksHeights() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))));
        List<Sights.Sight> l = Sights.list(CARBINE, state(t));
        assertEquals(2, l.size());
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
        assertEquals(45, c.cant());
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
                o.massKg(), o.mountLength(), o.slots());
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

    @Test
    void oneScopeOffersMainAndModelCantedSideChannel() {
        AttachmentDef base = def("optic");
        AttachmentDef.Sight main = new AttachmentDef.Sight(List.of(6.5F), true, "main_eye", "main_lens",
                null, null, 0, List.of(100F), null, 60, 0xFFFFFF);
        AttachmentDef.Sight side = new AttachmentDef.Sight(List.of(1F), false, "side_eye", "side_lens",
                null, null, 0, List.of(100F), null, 60, 0xFFFFFF, 0.1F, -0.05F);
        ModelAnchors frames = ModelAnchors.read(JsonParser.parseString("""
                {"nodes":[{"name":"main_eye"},{"name":"side_eye","translation":[0.1,-0.05,0],
                 "rotation":[0,0,-0.38268343,0.92387953]}]}
                """).getAsJsonObject());
        AttachmentDef scope = base.withSightHints(main, List.of(side), frames);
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
