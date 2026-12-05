package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.Slot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.wf.mineassault.attach.FitTest.CARBINE;
import static com.wf.mineassault.attach.FitTest.at;
import static com.wf.mineassault.attach.FitTest.def;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadoutTest {
    private static final List<Slot> SIGHT = List.of(Slot.SIGHT);
    private static final List<Slot> MAGNIFIER = List.of(Slot.MAGNIFIER);

    @Test
    void attachChecksFitAndSetsTree() {
        Loadout.Result r = Loadout.attach(CARBINE, state(Map.of()), SIGHT, at("optic", 3, Map.of()));
        assertNull(r.refusal());
        assertEquals(3, r.state().attachments().get(Slot.SIGHT).notch());
        assertEquals(Fit.Refusal.OCCUPIED, Loadout.attach(CARBINE, r.state(), SIGHT, at("rmr", 0, Map.of())).refusal());
        assertEquals(Fit.Refusal.NO_ITEM, Loadout.attach(CARBINE, r.state(), List.of(), at("rmr", 0, Map.of())).refusal());
        assertEquals(Fit.Refusal.RAIL_RANGE, Loadout.attach(CARBINE, state(Map.of()), SIGHT, at("optic", 99, Map.of())).refusal());
    }

    @Test
    void detachDropsMagnifierStateWithTheLastMagnifier() {
        GunState s = state(Map.of(Slot.SIGHT, at("optic", 0, Map.of()), Slot.MAGNIFIER, at("magnifier", 6, Map.of())))
                .withMagnifier(true);
        assertTrue(Sights.magnifiable(s));
        GunState out = Loadout.detach(CARBINE, s, MAGNIFIER).state();
        assertFalse(out.magnifier());
        assertTrue(out.attachments().containsKey(Slot.SIGHT));
        assertEquals(Fit.Refusal.EMPTY, Loadout.detach(CARBINE, out, MAGNIFIER).refusal());
        assertEquals(Fit.Refusal.EMPTY, Loadout.detach(CARBINE, out, List.of()).refusal());
    }

    @Test
    void slideMovesNotchOnlyWhereItFits() {
        GunState s = state(Map.of(Slot.SIGHT, at("optic", 0, Map.of()), Slot.MAGNIFIER, at("magnifier", 6, Map.of())));
        assertEquals(Fit.Refusal.RAIL_OVERLAP, Loadout.slide(CARBINE, s, MAGNIFIER, 5).refusal());
        assertEquals(15, Loadout.slide(CARBINE, s, MAGNIFIER, 15).state().attachments().get(Slot.MAGNIFIER).notch());
        assertEquals(Fit.Refusal.EMPTY, Loadout.slide(CARBINE, s, List.of(Slot.GRIP), 0).refusal());
    }

    @Test
    void settingsRefuseWithoutTheirPart() {
        GunState bare = state(Map.of());
        assertEquals(Fit.Refusal.NO_MAGNIFIER, Loadout.magnifier(bare, true).refusal());
        assertEquals(Fit.Refusal.NO_WEAPON, Loadout.under(bare, true).refusal());
        assertNull(Loadout.under(bare, false).refusal());
        assertEquals(Fit.Refusal.NO_SIGHT, Loadout.sight(CARBINE, bare, 99).refusal());
        assertEquals(Fit.Refusal.NO_ZERO, Loadout.zero(CARBINE, bare, List.of(), -1).refusal());
        assertEquals(Fit.Refusal.NO_RANGEFINDER, Loadout.range(bare, SIGHT, 10).refusal());
        assertEquals(Fit.Refusal.NO_SENSOR, Loadout.sensor(bare, SIGHT, 0).refusal());
    }
}
