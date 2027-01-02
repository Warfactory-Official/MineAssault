package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.platform.ids.Ids;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shipped packs. */
class EyeReliefTest {
    private static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.contentPacks", "content/packs")), ns -> false));
    private static final Map<ResourceLocation, Holder<Item>> ITEMS = new HashMap<>();
    private static final Slot SIGHT = Slot.SIGHT;

    private static Mount mount(ResourceLocation id, int notch) {
        return Mount.of(ITEMS.computeIfAbsent(id, k -> {
            ((MappedRegistry<Item>) BuiltInRegistries.ITEM).unfreeze();
            return Holder.direct(new AttachmentItem(C.attachments().get(k)));
        }), notch);
    }

    private static GunDef gun(String id) {
        return C.guns().get(Ids.parse(id));
    }

    private static GunState fitted(GunDef gun, Slot slot, ResourceLocation id) {
        int notch = gun.slots().get(slot).rail() == null ? 0
                : Fit.seatNotch(gun, Map.of(), List.of(slot), C.attachments().get(id));
        return notch < 0 ? null : FitTest.state(Map.of(slot, mount(id, notch)));
    }

    private static EyeRelief eye(GunDef gun, GunState s) {
        return Sights.list(gun, s).stream().map(x -> EyeRelief.of(gun, s, x)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
    }

    /** Handguard rail; NTW-20 rail ahead of the stock. */
    private static boolean outOfReach(GunDef gun, Slot slot, ResourceLocation id) {
        return slot.key().equals("rail_top_front")
                || gun.id().getPath().equals("ntw20") && id.getPath().equals("drs_th");
    }

    @Test
    void everyShippedPairStartsInTheEyeBox() {
        List<String> bad = new ArrayList<>();
        int pairs = 0;
        for (GunDef gun : C.guns().values()) {
            for (var slot : gun.slots().entrySet()) {
                for (ResourceLocation id : slot.getValue().accepts()) {
                    AttachmentDef a = C.attachments().get(id);
                    GunState s = a == null || a.sight() == null ? null : fitted(gun, slot.getKey(), id);
                    EyeRelief e = s == null ? null : eye(gun, s);
                    if (e == null) {
                        continue;
                    }
                    pairs++;
                    if (e.grade(e.at()) == EyeRelief.Grade.BAD && !outOfReach(gun, slot.getKey(), id)) {
                        bad.add("%s %s %s: %s eye %.0f target %.0f [%.0f, %.0f]".formatted(gun.id(), slot.getKey().key(), id,
                                e.grade(e.at()), e.at(), e.target(), e.lo(), e.hi()));
                    }
                }
            }
        }
        assertTrue(pairs > 1000, "pairs " + pairs);
        assertEquals(List.of(), bad, bad.size() + " of " + pairs);
    }

    @Test
    void dotLeavesTheEyeAtTheStock() {
        GunDef gun = gun("ma_bullpups:f2000");
        EyeRelief e = eye(gun, fitted(gun, SIGHT, Ids.parse("ma_attachments:eotech_xps2")));
        assertEquals(0, e.at(), 1e-3F);
        assertTrue(e.lens() > 150, "glass " + e.lens());
        assertEquals(EyeRelief.Grade.OPTIMAL, e.grade(e.lo()), "collimated: no eye box");
    }

    @Test
    void magnifierDefaultsBehindTheDot() {
        AttachmentDef g33 = C.attachments().get(Ids.parse("ma_attachments:g33"));
        List<String> bad = new ArrayList<>();
        int pairs = 0;
        for (GunDef gun : C.guns().values()) {
            for (var host : gun.slots().entrySet()) {
                if (!host.getValue().accepts().contains(g33.id())) {
                    continue;
                }
                for (var slot : gun.slots().entrySet()) {
                    if (slot.getKey().equals(host.getKey()) || !host.getValue().rail().equals(slot.getValue().rail())) {
                        continue;
                    }
                    for (ResourceLocation id : slot.getValue().accepts()) {
                        AttachmentDef a = C.attachments().get(id);
                        GunState s = a == null || a.sight() == null || a.sight().pip() || !a.slot().equals(SIGHT) ? null
                                : fitted(gun, slot.getKey(), id);
                        if (s == null) {
                            continue;
                        }
                        pairs++;
                        if (gun.id().getPath().equals("ak_107") || gun.id().getPath().equals("ak_108")
                                || gun.id().getPath().equals("l85a2") && id.getPath().equals("eotech_xps2")) {
                            continue; // Rail shorter than both.
                        }
                        List<Slot> path = List.of(host.getKey());
                        Map<Slot, Mount> room = Fit.roomBehind(gun, s.attachments(), path, g33);
                        int k = Fit.seatNotch(gun, room, path, g33);
                        int dot = room.get(slot.getKey()).notch();
                        GunState m = k < 0 ? s : s.withAttachments(Tree.with(room, path, mount(g33.id(), k)))
                                .withMagnifier(true);
                        EyeRelief e = eye(gun, m);
                        if (k < 0 || k > dot || e != null && e.grade(e.at()) == EyeRelief.Grade.BAD) {
                            bad.add("%s %s %s: rail %.0f eye %s feet %.0f + %.0f, dot %d g33 %d %s".formatted(gun.id(),
                                    slot.getKey().key(), id, gun.railLengthMm(host.getValue().rail()),
                                    gun.railEyeMm(host.getValue().rail()), g33.mountingFootprintMm(gun.metresPerUnit()),
                                    a.mountingFootprintMm(gun.metresPerUnit()), dot, k,
                                    e == null ? "-" : e.grade(e.at()) + " " + e.at() + " target " + e.target()));
                        }
                    }
                }
            }
        }
        assertTrue(pairs > 100, "pairs " + pairs);
        assertEquals(List.of(), bad, bad.size() + " of " + pairs);
    }

    @Test
    void scopeEyeMovesWithinReach() {
        GunDef gun = gun("ma_rifles:m4a1");
        List<Slot> path = List.of(SIGHT);
        GunState s = fitted(gun, SIGHT, Ids.parse("ma_attachments:vudu"));
        EyeRelief e = eye(gun, s);
        assertEquals(85, e.lens() - e.at(), 0.1F);
        assertEquals(e.min(), e.notch(1000));
        assertEquals(e.max(), e.notch(-1000));
        assertTrue(e.min() < 0 && e.max() > 0);
        GunState near = Loadout.relief(gun, s, path, e.min()).state();
        EyeRelief n = eye(gun, near);
        assertEquals(e.at() - e.min() * EyeRelief.STEP_MM, n.at(), 1e-3F);
        assertEquals(EyeRelief.Grade.BAD, n.grade(n.at()));
        assertEquals(e.target(), n.target(), 1e-3F);
        assertNull(Loadout.relief(gun, s, path, e.max()).refusal());
        assertEquals(Fit.Refusal.EYE_RANGE, Loadout.relief(gun, s, path, e.min() - 1).refusal());
        assertEquals(Fit.Refusal.EYE_RANGE, Loadout.relief(gun, s, path, e.max() + 1).refusal());
        assertEquals(Fit.Refusal.NO_SIGHT, Loadout.relief(gun, FitTest.state(Map.of()), path, 0).refusal());
    }
}
