package com.wf.mineassault.gun;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static com.wf.mineassault.gun.Feeds.*;
import static org.junit.jupiter.api.Assertions.*;

class GunLogicTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final Holder<Item> MAG = item("matest:stanag"), LOOSE = item("matest:belt_loose");

    static Holder<Item> item(String id) {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return Holder.direct(new PackMagazineItem(C.magazines().get(Ids.parse(id))));
    }

    static GunDef gun(String id) {
        return C.guns().get(Ids.parse(id));
    }

    static GunState withMag(GunDef def, MagContents c) {
        return new GunState(Optional.of(new MagRef(MAG, c)), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                def.fireModes().getFirst(), Map.of());
    }

    static GunState internal(GunDef def, MagContents c) {
        return new GunState(Optional.empty(), c, Optional.empty(), Bolt.READY, def.fireModes().getFirst(), Map.of());
    }

    @Test
    void magazineReloadComposesLoadSwapAndCharge() {
        GunDef rifle = gun("matestg:rifle");
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("swap", 0, 2, 1)));
        a.put(GunAction.LOAD_START, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.CHARGE, List.of(new GunDef.Segment("charge", 0, 0.5F, 1)));
        GunDef d = rifle.withAnimations(a);
        GunState dry = withMag(d, mag(1, BALL, 5));
        GunState chambered = GunLogic.chamberIfEmpty(d, dry);
        assertEquals(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), GunActions.magazineSteps(d, dry, 30, true, true));
        assertEquals(50, GunActions.magazineSteps(d, dry, 30, true, true).stream().mapToInt(x -> GunActions.stepTicks(d, x)).sum());
        assertEquals(List.of(GunAction.RELOAD_TACTICAL), GunActions.magazineSteps(d, chambered, 30, true, true));
        GunState unloaded = GunLogic.unloadMag(dry).after();
        assertEquals(List.of(GunAction.LOAD_START, GunAction.CHARGE), GunActions.magazineSteps(d, unloaded, 30, false, true));
        assertEquals(List.of(GunAction.LOAD_START), GunActions.magazineSteps(d, GunLogic.unloadMag(chambered).after(), 30, false, true),
                "round kept in the chamber");
        a.put(GunAction.RELOAD_EMPTY, List.of(new GunDef.Segment("empty", 0, 3, 1)));
        assertEquals(List.of(GunAction.RELOAD_EMPTY), GunActions.magazineSteps(rifle.withAnimations(a), dry, 30, true, true),
                "authored reloadEmpty wins");
        assertEquals(List.of(GunAction.RELOAD_EMPTY), GunActions.magazineSteps(rifle, withMag(rifle, mag(1, BALL, 5)), 30, true, true),
                "no charge clip");
    }

    @Test
    void openBoltRunDryChargesAfterTheSwap() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("swap", 0, 2, 1)));
        a.put(GunAction.RELOAD_EMPTY, List.of(new GunDef.Segment("empty", 0, 3, 1)));
        GunDef noCharge = gun("matestg:open_smg").withAnimations(Map.copyOf(a));
        a.put(GunAction.CHARGE, List.of(new GunDef.Segment("charge", 0, 0.5F, 1)));
        GunDef d = gun("matestg:open_smg").withAnimations(a);
        GunState dry = withMag(d, MagContents.EMPTY);
        assertEquals(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), GunActions.magazineSteps(d, dry, 30, true, true));
        assertEquals(List.of(GunAction.RELOAD_TACTICAL), GunActions.magazineSteps(d, withMag(d, mag(1, BALL, 5)), 30, true, true),
                "bolt held back");
        assertEquals(List.of(GunAction.RELOAD_EMPTY), GunActions.magazineSteps(noCharge, dry, 30, true, true));
    }

    @Test
    void beltFeedOnlyForALoadedBox() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("swap", 0, 2, 1)));
        a.put(GunAction.LOAD_START, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.BELT_FEED, List.of(new GunDef.Segment("feed", 0, 1.5F, 1)));
        GunDef d = gun("matestg:rifle").withAnimations(a);
        GunState unloaded = GunLogic.unloadMag(withMag(d, mag(1, BALL, 5))).after();
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED), GunActions.magazineSteps(d, unloaded, 50, false, true));
        assertEquals(List.of(GunAction.LOAD_START), GunActions.magazineSteps(d, unloaded, 0, false, true), "empty box: no belt");
        GunState chambered = GunLogic.chamberIfEmpty(d, withMag(d, mag(1, BALL, 5)));
        assertEquals(List.of(GunAction.RELOAD_TACTICAL), GunActions.magazineSteps(d, chambered, 0, true, true));
        assertEquals(List.of(GunAction.RELOAD_TACTICAL, GunAction.BELT_FEED), GunActions.magazineSteps(d, chambered, 50, true, true));
        a.put(GunAction.BELT_FEED_OPEN, List.of(new GunDef.Segment("feedOpen", 0, 1, 1)));
        GunDef o = gun("matestg:rifle").withAnimations(a);
        assertEquals(List.of(GunAction.RELOAD_TACTICAL, GunAction.BELT_FEED_OPEN), GunActions.magazineSteps(o, chambered, 50, true, true));
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED), GunActions.magazineSteps(o, unloaded, 50, false, true),
                "cover still closed");
    }

    @Test
    void openBoltBeltRacksOnlyWhenDry() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("swap", 0, 2, 1)));
        a.put(GunAction.RELOAD_EMPTY, List.of(new GunDef.Segment("swap", 0, 3, 1)));
        a.put(GunAction.LOAD_START, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.BELT_FEED, List.of(new GunDef.Segment("feed", 0, 1.5F, 1)));
        a.put(GunAction.CHARGE, List.of(new GunDef.Segment("charge", 0, 0.5F, 1)));
        GunDef lmg = gun("matestg:lmg").withAnimations(a);
        GunState loaded = withMag(lmg, mag(1, BALL, 5)), out = GunLogic.unloadMag(loaded).after();
        assertEquals(List.of(GunAction.BELT_FEED, GunAction.CHARGE), GunActions.magazineSteps(lmg, out, 50, false, false));
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED, GunAction.CHARGE), GunActions.magazineSteps(lmg, out, 50, false, true));
        assertEquals(List.of(GunAction.BELT_FEED), GunActions.magazineSteps(lmg, loaded, 50, false, false), "still cocked");
    }

    /**
     * Boxless belt (seated / incoming has no {@link com.wf.mineassault.pack.def.MagazineDef.Display#model}) at
     * either end: no magazine motion to show, straight to beltFeed.
     */
    @Test
    void beltFeedSkipsMagMotionForABoxlessBelt() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("swap", 0, 2, 1)));
        a.put(GunAction.LOAD_START, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.BELT_FEED, List.of(new GunDef.Segment("feed", 0, 1.5F, 1)));
        GunDef d = gun("matestg:rifle").withAnimations(a);
        GunState unloaded = GunLogic.unloadMag(withMag(d, mag(1, BALL, 5))).after();
        // "loose seated" is any mag-present state here: seatedBoxed is caller-supplied, decoupled from s.mag().
        GunState looseSeated = withMag(d, mag(1, BALL, 5));
        assertEquals(List.of(GunAction.BELT_FEED), GunActions.magazineSteps(d, unloaded, 50, false, false),
                "nothing seated, boxless incoming: no magazine motion at all");
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED), GunActions.magazineSteps(d, unloaded, 50, false, true),
                "nothing seated, boxed incoming: magIn only");
        assertEquals(List.of(GunAction.BELT_FEED), GunActions.magazineSteps(d, looseSeated, 50, false, false),
                "loose seated, boxless incoming: nothing to remove or insert");
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED), GunActions.magazineSteps(d, looseSeated, 50, false, true),
                "loose seated, boxed incoming: no removal, magIn only");
        assertEquals(List.of(GunAction.LOAD_START), GunActions.magazineSteps(d, looseSeated, 0, false, false),
                "loose seated, nothing incoming: still no removal motion");
        a.put(GunAction.BELT_REMOVE, List.of(new GunDef.Segment("off", 0, 1.5F, 1)));
        GunDef r = d.withAnimations(a);
        assertEquals(List.of(GunAction.BELT_REMOVE, GunAction.BELT_FEED), GunActions.magazineSteps(r, looseSeated, 50, false, false),
                "loose seated, loose incoming, beltRemove authored: old belt off first");
        assertEquals(List.of(GunAction.BELT_FEED), GunActions.magazineSteps(r, unloaded, 50, false, false));
    }

    /**
     * {@link GunAction#MAG_IN_TACTICAL}/{@link GunAction#MAG_IN_EMPTY} authored: box-out (RELOAD_TACTICAL/EMPTY) and
     * box-in split in two, chained only when a box is actually going back in; boxed -> boxless shows just the
     * box-out half.
     */
    @Test
    void magInSplitsOffTheBoxOutHalfWhenAuthored() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.RELOAD_TACTICAL, List.of(new GunDef.Segment("out", 0, 1, 1)));
        a.put(GunAction.MAG_IN_TACTICAL, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.RELOAD_EMPTY, List.of(new GunDef.Segment("emptyOut", 0, 1, 1)));
        a.put(GunAction.MAG_IN_EMPTY, List.of(new GunDef.Segment("emptyIn", 0, 1, 1)));
        GunDef d = gun("matestg:rifle").withAnimations(a);
        GunState dry = withMag(d, mag(1, BALL, 5));
        GunState chambered = GunLogic.chamberIfEmpty(d, withMag(d, mag(1, BALL, 5)));
        assertEquals(List.of(GunAction.RELOAD_TACTICAL, GunAction.MAG_IN_TACTICAL),
                GunActions.magazineSteps(d, chambered, 30, true, true), "boxed -> boxed: both halves, tactical");
        assertEquals(List.of(GunAction.RELOAD_TACTICAL), GunActions.magazineSteps(d, chambered, 30, true, false),
                "boxed -> boxless: box-out only, no phantom box going in");
        assertEquals(List.of(GunAction.RELOAD_EMPTY, GunAction.MAG_IN_EMPTY),
                GunActions.magazineSteps(d, dry, 30, true, true), "boxed -> boxed: both halves, empty-chamber");
        assertEquals(List.of(GunAction.RELOAD_EMPTY), GunActions.magazineSteps(d, dry, 30, true, false),
                "boxed -> boxless, empty-chamber: box-out only");
    }

    /** Loose belt fired dry leaves the gun => next reload is a load (beltFeed only), never a removal. */
    @Test
    void looseBeltFiredDryUnseats() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.BELT_REMOVE, List.of(new GunDef.Segment("off", 0, 1.5F, 1)));
        a.put(GunAction.BELT_FEED, List.of(new GunDef.Segment("feed", 0, 1.5F, 1)));
        GunDef d = gun("matestg:lmg").withAnimations(a);
        GunState s = new GunState(Optional.of(new MagRef(LOOSE, mag(1, BALL, 2))), MagContents.EMPTY, Optional.empty(),
                Bolt.READY, d.fireModes().getFirst(), Map.of());
        s = GunLogic.consume(d, s).after();
        assertTrue(s.mag().isPresent(), "rounds left: belt stays");
        s = GunLogic.consume(d, s).after();
        assertTrue(s.mag().isEmpty(), "last round: belt gone");
        assertEquals(List.of(GunAction.BELT_FEED), GunActions.magazineSteps(d, s, 50, false, false));
        GunState box = withMag(d, mag(1, BALL, 1));
        assertTrue(GunLogic.consume(d, box).after().mag().isPresent(), "box fired dry stays seated");
    }

    /** {@link GunAction#BELT_REMOVE} authored: a loose belt is shown leaving before a box goes in. */
    @Test
    void beltRemovePlaysBeforeLoadStartForALooseSeatedBelt() {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.LOAD_START, List.of(new GunDef.Segment("in", 0, 1, 1)));
        a.put(GunAction.BELT_REMOVE, List.of(new GunDef.Segment("out", 0, 1, 1)));
        GunDef d = gun("matestg:rifle").withAnimations(a);
        GunState looseSeated = withMag(d, mag(1, BALL, 5));
        GunState nothingSeated = GunLogic.unloadMag(looseSeated).after();
        assertEquals(List.of(GunAction.BELT_REMOVE, GunAction.LOAD_START),
                GunActions.magazineSteps(d, looseSeated, 30, false, true), "loose belt seated: shown leaving first");
        assertEquals(List.of(GunAction.LOAD_START), GunActions.magazineSteps(d, nothingSeated, 30, false, true),
                "nothing seated: nothing to show leaving");
    }

    @Test
    void closedBoltChambersAndFiresChamberFirst() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = GunLogic.chamberIfEmpty(rifle, withMag(rifle, mag(1, BALL, 1, AP, 2)));
        assertEquals(Optional.of(AP), s.chamber());
        assertEquals(2, s.mag().orElseThrow().contents().total());
        assertEquals(3, GunLogic.roundsLeft(rifle, s));
        assertTrue(GunLogic.tactical(rifle, s));
        GunLogic.Shot a = GunLogic.consume(rifle, s);
        assertEquals(AP, a.round());
        assertEquals(Optional.of(AP), a.after().chamber());
        GunLogic.Shot b = GunLogic.consume(rifle, a.after());
        GunLogic.Shot c = GunLogic.consume(rifle, b.after());
        assertEquals(BALL, c.round());
        assertTrue(c.after().chamber().isEmpty());
        assertFalse(GunLogic.tactical(rifle, c.after()));
        assertNull(GunLogic.consume(rifle, c.after()), "dry");
    }

    @Test
    void closedBoltWithoutChamberDoesNotFire() {
        GunDef rifle = gun("matestg:rifle");
        assertNull(GunLogic.consume(rifle, withMag(rifle, mag(1, BALL, 5))));
    }

    @Test
    void openBoltFiresFromFeed() {
        GunDef lmg = gun("matestg:lmg");
        GunState s = GunLogic.chamberIfEmpty(lmg, withMag(lmg, mag(1, BALL, 2)));
        assertTrue(s.chamber().isEmpty(), "open bolt never chambers");
        assertTrue(GunLogic.tactical(lmg, s));
        GunLogic.Shot a = GunLogic.consume(lmg, s);
        assertEquals(BALL, a.round());
        assertEquals(1, a.after().mag().orElseThrow().contents().total());
        assertNull(GunLogic.consume(lmg, GunLogic.consume(lmg, a.after()).after()));
    }

    @Test
    void manualActionNeedsCycle() {
        GunDef sg = gun("matestg:shotgun");
        GunState s = GunLogic.chamberIfEmpty(sg, internal(sg, mag(1, BALL, 2)));
        assertEquals(1, s.internal().total());
        GunLogic.Shot a = GunLogic.consume(sg, s);
        assertEquals(Bolt.SPENT, a.after().bolt());
        assertTrue(a.after().chamber().isEmpty());
        assertNull(GunLogic.consume(sg, a.after()), "spent bolt");
        GunLogic.Cycled cy = GunLogic.cycle(sg, a.after());
        assertNull(cy.ejected());
        assertEquals(Bolt.READY, cy.after().bolt());
        assertEquals(Optional.of(BALL), cy.after().chamber());
        assertEquals(0, cy.after().internal().total());
    }

    @Test
    void cycleEjectsLiveRound() {
        GunDef sg = gun("matestg:shotgun");
        GunState s = GunLogic.chamberIfEmpty(sg, internal(sg, mag(1, BALL, 1, AP, 1)));
        GunLogic.Cycled cy = GunLogic.cycle(sg, s);
        assertEquals(AP, cy.ejected());
        assertEquals(Optional.of(BALL), cy.after().chamber());
        assertThrows(IllegalArgumentException.class, () -> GunLogic.cycle(gun("matestg:rifle"), s));
    }

    @Test
    void internalLoadRefusesOverfill() {
        GunDef sg = gun("matestg:shotgun");
        GunState s = GunLogic.loadInternal(sg, internal(sg, MagContents.EMPTY), BALL, 4);
        assertEquals(0, GunLogic.internalFree(sg, s));
        GunState full = s;
        assertThrows(IllegalArgumentException.class, () -> GunLogic.loadInternal(sg, full, BALL, 1));
    }

    @Test
    void modeCycles() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = withMag(rifle, MagContents.EMPTY);
        assertEquals(GunDef.FireMode.SEMI, s.mode());
        s = GunLogic.nextMode(rifle, s);
        assertEquals(GunDef.FireMode.AUTO, s.mode());
        assertEquals(GunDef.FireMode.SEMI, GunLogic.nextMode(rifle, s).mode());
    }

    @Test
    void calibreAcceptance() {
        GunDef sg = gun("matestg:shotgun");
        assertTrue(GunLogic.acceptsRound(sg, C.rounds().get(Ids.parse("matest:r12g")).variant()));
        assertFalse(GunLogic.acceptsRound(sg, C.rounds().get(Ids.parse("matest:r556")).variant()));
        var stanag = C.magazines().get(Ids.parse("matest:stanag"));
        assertTrue(GunLogic.acceptsRound(stanag, C.rounds().get(Ids.parse("matest:r556_ap")).variant()));
        assertFalse(GunLogic.acceptsRound(stanag, C.rounds().get(Ids.parse("matest:r12g")).variant()));
        assertTrue(GunLogic.acceptsMagazine(gun("matestg:rifle"), stanag));
        assertFalse(GunLogic.acceptsMagazine(gun("matestg:lmg"), stanag));
        assertFalse(GunLogic.acceptsMagazine(sg, stanag));
    }

    @Test
    void actionTimesFromSegments() {
        // reloadTactical: 1 s + 1.5 s / 1.2
        assertEquals(45, ActionTimes.ticks(gun("matestg:rifle"), GunAction.RELOAD_TACTICAL));
        assertEquals(45, ActionTimes.ticks(gun("matestg:rifle"), GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL));
        assertEquals(50, ActionTimes.ticks(gun("matestg:pistol"), GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL));
        GunDef sg = gun("matestg:shotgun");
        assertEquals(4, ActionTimes.ticks(sg, GunAction.LOAD_START));
        assertEquals(5, ActionTimes.ticks(sg, GunAction.LOAD_LOOP));
        assertEquals(10, ActionTimes.ticks(sg, GunAction.CYCLE));
    }

    @Test
    void fireHeatsAndJamsDeterministically() {
        GunDef lmg = gun("matestg:lmg");
        GunState s = withMag(lmg, mag(1, BALL, 50));
        GunLogic.Shot sh = GunLogic.fire(lmg, s, 0, 7, true);
        assertEquals(BarrelState.AMBIENT + lmg.barrel().perShot(), sh.after().barrel().temp());
        assertEquals(Bolt.READY, sh.after().bolt(), "cold => never jams");
        GunState hot = s.withBarrel(new BarrelState(lmg.barrel().max(), 0, 0));
        int jams = 0;
        for (long seed = 0; seed < 4000; seed++) {
            Bolt b = GunLogic.fire(lmg, hot, 0, seed, true).after().bolt();
            assertEquals(b, GunLogic.fire(lmg, hot, 0, seed, true).after().bolt(), "same seed, same verdict");
            jams += b == Bolt.JAMMED ? 1 : 0;
        }
        assertTrue(jams > 60 && jams < 180, "jams " + jams + " at 0.03");
    }

    @Test
    void lastRoundAndManualActionNeverJam() {
        GunDef lmg = gun("matestg:lmg");
        GunState last = withMag(lmg, mag(1, BALL, 1)).withBarrel(new BarrelState(800, 0, 1));
        for (long seed = 0; seed < 500; seed++) {
            assertEquals(Bolt.READY, GunLogic.fire(lmg, last, 0, seed, true).after().bolt());
        }
        GunDef sg = gun("matestg:shotgun");
        assertEquals(GunDef.Action.MANUAL, sg.action());
        GunState pump = GunLogic.chamberIfEmpty(sg, internal(sg, mag(1, BALL, 4)))
                .withBarrel(new BarrelState(800, 0, 1));
        for (long seed = 0; seed < 500; seed++) {
            assertEquals(Bolt.SPENT, GunLogic.fire(sg, pump, 0, seed, true).after().bolt());
        }
    }

    @Test
    void clearJamLosesOneRound() {
        GunDef lmg = gun("matestg:lmg");
        GunState open = withMag(lmg, mag(1, BALL, 5)).withChamber(Optional.empty(), Bolt.JAMMED);
        assertNull(GunLogic.consume(lmg, open));
        GunState cleared = GunLogic.clearJam(lmg, open);
        assertEquals(Bolt.READY, cleared.bolt());
        assertEquals(4, GunLogic.roundsLeft(lmg, cleared));
        GunDef rifle = gun("matestg:rifle");
        GunState closed = withMag(rifle, mag(1, BALL, 5)).withChamber(Optional.of(AP), Bolt.JAMMED);
        assertNull(GunLogic.consume(rifle, closed));
        GunState c = GunLogic.clearJam(rifle, closed);
        assertEquals(Optional.of(BALL), c.chamber(), "jammed AP lost, next chambered");
        assertEquals(5, GunLogic.roundsLeft(rifle, c));
        assertThrows(IllegalArgumentException.class, () -> GunLogic.clearJam(rifle, c));
    }

    @Test
    void unjamAndBarrelChangeTimes() {
        GunDef lmg = gun("matestg:lmg");
        assertEquals(30, ActionTimes.ticks(lmg, GunActions.UNJAM), "no unjam / charge clip => 1.5 s");
        assertEquals(100, ActionTimes.ticks(lmg, GunAction.BARREL_CHANGE), "swap.self");
        assertEquals(40, ActionTimes.ticks(lmg, GunAction.BARREL_ASSIST), "swap.coop");
        assertTrue(lmg.barrel().quickChange());
        assertFalse(gun("matestg:rifle").barrel().quickChange());
    }
}
