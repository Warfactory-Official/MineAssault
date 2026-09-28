package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FitTest {
    static final Content C = PackLoader.link(PackLoader.load(null, Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef CARBINE = C.guns().get(ResourceLocation.parse("matestg:carbine"));
    static final Map<String, Holder<Item>> ITEMS = new HashMap<>();

    static AttachmentDef def(String id) {
        return C.attachments().get(ResourceLocation.parse("matest:" + id));
    }

    /** Items outside the frozen registry: JUnit has no RegisterEvent. */
    static synchronized Holder<Item> item(String id) {
        return ITEMS.computeIfAbsent(id, k -> {
            ((MappedRegistry<Item>) BuiltInRegistries.ITEM).unfreeze();
            return Holder.direct(new AttachmentItem(def(k)));
        });
    }

    static Mount at(String id, int notch, Map<Slot, Mount> children) {
        return new Mount(item(id), notch, 0, children);
    }

    static GunState state(Map<Slot, Mount> tree) {
        return new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                GunDef.FireMode.SEMI, tree);
    }

    /** Optic [0, 60) mm; magnifier 50 mm, offset mount 25 mm on the 200 mm rail. */
    @Test
    void railRangeAndOverlap() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of()));
        List<Slot> mag = List.of(Slot.MAGNIFIER);
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Fit.check(CARBINE, t, mag, def("magnifier"), 5, false), "[50, 100)");
        assertNull(Fit.check(CARBINE, t, mag, def("magnifier"), 6, false), "[60, 110) touches, no overlap");
        assertNull(Fit.check(CARBINE, t, mag, def("magnifier"), 15, false), "[150, 200) = rail end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, mag, def("magnifier"), 16, false), "past end");
        assertEquals(Fit.Refusal.RAIL_RANGE, Fit.check(CARBINE, t, mag, def("magnifier"), -1, false), "before start");
        assertEquals(6, Fit.firstNotch(CARBINE, t, mag, def("magnifier")));
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t, List.of(Slot.SIGHT), def("rmr"), 10, false));
        assertEquals(Fit.Refusal.NOT_ACCEPTED, Fit.check(CARBINE, Map.of(), List.of(Slot.SIGHT), def("magnifier"), 0,
                false));
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, t, List.of(Slot.GRIP), def("rmr"), 0, false));
    }

    /** Slide: the mount itself never blocks; its neighbours do. */
    @Test
    void slideIgnoresItself() {
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 0, Map.of()), Slot.MAGNIFIER, at("magnifier", 10, Map.of()));
        List<Slot> sight = List.of(Slot.SIGHT);
        assertNull(Fit.check(CARBINE, t, sight, def("optic"), 4, true), "[40, 100) vs [100, 150)");
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Fit.check(CARBINE, t, sight, def("optic"), 5, true));
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t, sight, def("optic"), 4, false));
    }

    /** Nested: the optic's own sight slot (piggyback), only while the optic is fitted; never a rail. */
    @Test
    void nestedSlots() {
        List<Slot> piggy = List.of(Slot.SIGHT, Slot.SIGHT);
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, Map.of(), piggy, def("rmr"), 0, false), "no parent");
        Map<Slot, Mount> t = Map.of(Slot.SIGHT, at("optic", 3, Map.of()));
        assertNull(Fit.check(CARBINE, t, piggy, def("rmr"), 99, false), "off-rail: notch ignored");
        Map<Slot, Mount> t2 = Tree.with(t, piggy, Mount.of(item("rmr"), 0));
        assertEquals(item("rmr"), Tree.mount(t2, piggy).item());
        assertEquals(3, Tree.mount(t2, List.of(Slot.SIGHT)).notch(), "parent kept");
        assertEquals(Fit.Refusal.OCCUPIED, Fit.check(CARBINE, t2, piggy, def("rmr"), 0, false));
        assertEquals(t, Tree.with(t2, piggy, null), "removed");
        assertEquals(Fit.Refusal.NO_SLOT, Fit.check(CARBINE, t2, List.of(Slot.SIGHT, Slot.SIGHT, Slot.SIGHT),
                def("rmr"), 0, false), "rmr declares no slots");
    }
}
