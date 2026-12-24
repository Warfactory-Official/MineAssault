package com.wf.mineassault.view;

import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class GunDrawStateTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")),
            ns -> false));
    static final GunDef MAGGUN = C.guns().get(Ids.parse("matestg:magtest"));
    static final GunDef RIFLE = C.guns().get(Ids.parse("matestg:rifle"));
    static final GunDef SHOTGUN = C.guns().get(Ids.parse("matestg:shotgun"));
    static final MagazineDef BOX = C.magazines().get(Ids.parse("matest:mag_box"));
    static final MagazineDef DRUM = C.magazines().get(Ids.parse("matest:mag_drum"));
    static final ResourceLocation BALL = Ids.parse("wflib:5.56x45/ball");
    static final ResourceLocation SHELL = Ids.parse("matest:shell");
    static final ResourceLocation GRENADE = Ids.parse("matest:r40mm");

    static MagContents rounds(int n) {
        List<Run> runs = new ArrayList<>();
        if (n > 0) {
            runs.add(new Run(BALL, n));
        }
        return MagContents.of(runs, 1);
    }

    static MagRef box(int n) {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return new MagRef(Holder.direct(new PackMagazineItem(BOX)), rounds(n));
    }

    static GunState seated(GunDef def, MagRef m) {
        return new GunState(Optional.of(m), MagContents.EMPTY, Optional.empty(), Bolt.READY, def.fireModes().getFirst(),
                Map.of());
    }

    static GunState internal(GunDef def, int n) {
        return new GunState(Optional.empty(), rounds(n), Optional.empty(), Bolt.READY, def.fireModes().getFirst(),
                Map.of());
    }

    static GunDrawState.Feed feed(boolean unload, boolean swap, boolean dropAtSwap, MagIncoming in,
                                  GunDrawState.Rounds r) {
        return new GunDrawState.Feed(() -> in, unload, swap, dropAtSwap, r);
    }

    static GunDrawState.Plan plan(GunDef def, GunState s, GunAction a, GunDrawState.Feed f) {
        return GunDrawState.plan(def, s, a, f, true, true, false);
    }

    static final GunDrawState.Rounds NONE = (w, st) -> null;
    static final MagIncoming DRUM_IN = new MagIncoming(DRUM, 100);

    @Test
    void seatedMagazineDrawnWhenIdle() {
        boolean[] queried = {false};
        GunDrawState.Feed f = new GunDrawState.Feed(() -> {
            queried[0] = true;
            return DRUM_IN;
        }, false, false, true, NONE);
        MagRef m = box(7);
        GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, m), GunAction.IDLE, f);
        assertFalse(queried[0], "incoming queried only while reloading / swapPending");
        assertSame(m, p.mag());
        assertFalse(p.drop());
        assertSame(BOX, p.md().def());
        assertFalse(p.md().incoming());
        assertTrue(p.shownMag());
        assertEquals(7, p.rounds());
        assertEquals(BOX.capacity(), p.capacity());
        assertNull(p.incomingRound());
    }

    @Test
    void emptySeatedMagazineShowsNoRounds() {
        GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, box(0)), GunAction.IDLE_EMPTY, feed(false, false, false, null, NONE));
        assertSame(BOX, p.md().def());
        assertEquals(0, p.rounds());
        assertEquals(0, p.shown());
        assertTrue(p.shownMag());
    }

    @Test
    void reloadDropsSeatedAndShowsIncoming() {
        MagRef m = box(7);
        GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, m), GunAction.RELOAD_TACTICAL, feed(false, false, false, DRUM_IN, NONE));
        assertTrue(p.drop());
        assertSame(m, p.mag());
        assertSame(DRUM, p.md().def());
        assertTrue(p.md().incoming());
        assertEquals(100, p.rounds());
        assertEquals(DRUM.capacity(), p.capacity());
        assertTrue(p.shownMag());
    }

    @Test
    void reloadWithoutDropSlotOrChannelKeepsSeatedUntilStep() {
        GunState s = seated(MAGGUN, box(7));
        GunDrawState.Feed f = feed(false, false, false, DRUM_IN, NONE);
        GunDrawState.Plan noSlot = GunDrawState.plan(MAGGUN, s, GunAction.RELOAD_TACTICAL, f, false, true, false);
        assertFalse(noSlot.drop());
        assertSame(BOX, noSlot.md().def());
        assertEquals(7, noSlot.rounds());
        GunDrawState.Plan noChannel = GunDrawState.plan(MAGGUN, s, GunAction.RELOAD_TACTICAL, f, true, false, false);
        assertFalse(noChannel.drop());
        GunDrawState.Plan inStep = GunDrawState.plan(MAGGUN, s, GunAction.MAG_IN_TACTICAL, f, false, false, false);
        assertSame(DRUM, inStep.md().def(), "box already out: incoming seats");
        GunDrawState.Plan swapped = GunDrawState.plan(MAGGUN, seated(MAGGUN, box(0)), GunAction.RELOAD_EMPTY, f, false, false,
                false, 0, true);
        assertEquals(100, swapped.rounds(), "dry gun, one-piece reload: the new box's rounds, not the old one's none");
    }

    @Test
    void swapPendingDropsOnlyInThirdPerson() {
        GunState s = seated(MAGGUN, box(7));
        GunDrawState.Plan first = plan(MAGGUN, s, GunAction.IDLE, feed(false, true, false, DRUM_IN, NONE));
        assertFalse(first.drop());
        assertSame(DRUM, first.md().def(), "swap pending: incoming shown seated");
        assertTrue(first.md().incoming());
        GunDrawState.Plan third = plan(MAGGUN, s, GunAction.IDLE, feed(false, true, true, DRUM_IN, NONE));
        assertTrue(third.drop());
        assertSame(DRUM, third.md().def());
    }

    @Test
    void swapPendingNoIncomingKeepsSeated() {
        GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, box(7)), GunAction.IDLE, feed(false, true, true, null, NONE));
        assertFalse(p.drop());
        assertSame(BOX, p.md().def());
        assertFalse(p.md().incoming());
    }

    @Test
    void swapPendingIgnoredWhileReloading() {
        GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, box(7)), GunAction.RELOAD_TACTICAL, feed(false, true, false, DRUM_IN, NONE));
        assertTrue(p.drop(), "reload clip drives the drop, not swapPending");
        assertSame(DRUM, p.md().def());
    }

    @Test
    void unloadPredictionRemovesSeatedOutsideReload() {
        GunState s = seated(MAGGUN, box(7));
        GunDrawState.Plan idle = plan(MAGGUN, s, GunAction.IDLE, feed(true, false, false, null, NONE));
        assertNull(idle.mag());
        assertNull(idle.md());
        assertFalse(idle.shownMag());
        assertEquals(0, idle.rounds());
        GunDrawState.Plan unloading = plan(MAGGUN, s, GunAction.UNLOAD, feed(true, false, false, null, NONE));
        assertSame(BOX, unloading.md().def(), "UNLOAD clip itself keeps the seated drawn");
        assertEquals(7, unloading.rounds());
    }

    @Test
    void internalLoadShowsIncomingRoundWhileRoomLeft() {
        GunState s = internal(SHOTGUN, 1);
        int cap = ((GunDef.Feed.Internal) SHOTGUN.feed()).capacity();
        List<Object[]> asked = new ArrayList<>();
        GunDrawState.Rounds r = (w, st) -> {
            asked.add(new Object[]{w, st});
            return SHELL;
        };
        GunDrawState.Plan p = plan(SHOTGUN, s, GunAction.LOAD_LOOP, feed(false, false, false, null, r));
        assertSame(SHELL, p.incomingRound());
        assertEquals(1, p.rounds());
        assertEquals(cap, p.capacity());
        assertEquals(2, p.shown());
        assertSame(SHOTGUN, asked.getFirst()[0]);
        assertSame(s, asked.getFirst()[1]);
        assertNull(plan(SHOTGUN, s, GunAction.IDLE, feed(false, false, false, null, r)).incomingRound());
        assertNull(plan(SHOTGUN, internal(SHOTGUN, cap), GunAction.LOAD_LOOP, feed(false, false, false, null, r)).incomingRound());
                assertEquals(1, GunDrawState.plan(SHOTGUN, s, GunAction.LOAD_LOOP, feed(false, false, false, null, r), true, true,
                true).shown(), "held-round node carries the incoming round");
        GunDrawState.Plan stale = plan(SHOTGUN, s, GunAction.LOAD_START_EMPTY, feed(false, false, false, DRUM_IN, r));
        assertNull(stale.md(), "magazine left over from another gun's swap");
        assertSame(SHELL, stale.incomingRound());
    }

    @Test
    void seatedRoundsShowBeforeTheServerCountsThem() {
        int cap = ((GunDef.Feed.Internal) SHOTGUN.feed()).capacity();
        GunDrawState.Feed f = feed(false, false, false, null, (w, st) -> SHELL);
        GunState late = internal(SHOTGUN, 1);
        assertEquals(2, GunDrawState.plan(SHOTGUN, late, GunAction.LOAD_LOOP, f, true, true, true, 2, false).rounds());
        assertEquals(1, GunDrawState.plan(SHOTGUN, late, GunAction.LOAD_LOOP, f, true, true, true, 0, false).rounds());
        assertEquals(cap, GunDrawState.plan(SHOTGUN, late, GunAction.LOAD_END, f, true, true, true, cap + 1, false).rounds());
    }

    @Test
    void underbarrelNotSelectedLoadAsksHostForRound() {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount m = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(Ids.parse("matest:underbarrel")))),
                0, 0, Map.of());
        GunState s = internal(SHOTGUN, 1).withAttachments(Map.of(Slot.GRIP, m));
        GunDef[] def = new GunDef[1];
        GunState[] state = new GunState[1];
        GunDrawState.Rounds r = (w, st) -> {
            def[0] = w;
            state[0] = st;
            return SHELL;
        };
        assertSame(SHELL, GunDrawState.underRound(SHOTGUN, s, GunAction.LOAD_START, false, r));
        assertSame(SHOTGUN, def[0], "not selected => host def");
        assertSame(s, state[0], "not selected => host state");
    }

    @Test
    void underbarrelSelectedLoadAsksUnderWeaponWithItsState() {
        GunState s = armedRifle(Optional.empty(), 0);
        GunDef[] def = new GunDef[1];
        GunState[] state = new GunState[1];
        GunDrawState.Rounds r = (w, st) -> {
            def[0] = w;
            state[0] = st;
            return GRENADE;
        };
        assertSame(GRENADE, GunDrawState.underRound(RIFLE, s, GunAction.LOAD_LOOP, false, r));
        assertEquals(Ids.parse("matest:underbarrel"), def[0].id());
        assertTrue(state[0].internal().isEmpty());
        assertNull(GunDrawState.underRound(RIFLE, s, GunAction.IDLE, false, r), "empty, no fallback");
    }

    @Test
    void underbarrelRoundFallsBackToInternalThenChamber() {
        GunDrawState.Rounds never = (w, st) -> {
            throw new AssertionError("not loading");
        };
        GunState loaded = armedRifle(Optional.empty(), 1);
        assertEquals(GRENADE, GunDrawState.underRound(RIFLE, loaded, GunAction.IDLE, false, never));
        GunState chambered = armedRifle(Optional.of(GRENADE), 0);
        assertNull(GunDrawState.underRound(RIFLE, chambered, GunAction.IDLE, false, never));
        assertEquals(GRENADE, GunDrawState.underRound(RIFLE, chambered, GunAction.IDLE, true, never));
        assertEquals(GRENADE, GunDrawState.underRound(RIFLE, loaded, GunAction.IDLE, true, never), "internal first");
    }

    static GunState armedRifle(Optional<ResourceLocation> chamber, int n) {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        MagContents c = n == 0 ? MagContents.EMPTY : MagContents.of(List.of(new Run(GRENADE, n)), 1);
        Mount m = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(Ids.parse("matest:underbarrel")))),
                0, 0, Map.of()).withLoaded(c, chamber, Bolt.READY);
        return seated(RIFLE, box(5)).withAttachments(Map.of(Slot.GRIP, m)).withUnder(true);
    }

    @Test
    void heldRoundNodeCarriesIncomingRound() {
        assertEquals(3, GunDrawState.shownRounds(3, true, true));
        assertEquals(4, GunDrawState.shownRounds(3, true, false));
        assertEquals(3, GunDrawState.shownRounds(3, false, false));
    }

    @Test
    void loadingNeedsNoMagRoomAndLoadAction() {
        assertTrue(GunDrawState.loading(false, 2, 5, GunAction.LOAD_LOOP));
        assertTrue(GunDrawState.loading(false, 0, 5, GunAction.LOAD_START));
        assertFalse(GunDrawState.loading(true, 2, 5, GunAction.LOAD_LOOP));
        assertFalse(GunDrawState.loading(false, 5, 5, GunAction.LOAD_LOOP));
        assertFalse(GunDrawState.loading(false, 2, 5, GunAction.IDLE));
        assertFalse(GunDrawState.loading(false, 2, 5, null));
    }

    @Test
    void droppingSwapGatedByViewer() {
        assertTrue(GunDrawState.dropping(true, false, false, true, true, true, true));
        assertFalse(GunDrawState.dropping(false, true, false, true, true, true, true));
        assertTrue(GunDrawState.dropping(false, true, true, true, true, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, false, true, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, false, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, true, false, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, true, true, false));
    }

    @Test
    void stillGunSeatsItsRoundsThenItsCases() {
        MagContents two = rounds(2);
        assertEquals(new HeldRounds.Seated(BALL, false), HeldRounds.seated(1, two, 3, SHELL));
        assertEquals(new HeldRounds.Seated(SHELL, true), HeldRounds.seated(2, two, 3, SHELL));
        assertEquals(new HeldRounds.Seated(SHELL, true), HeldRounds.seated(4, two, 3, SHELL));
        assertNull(HeldRounds.seated(5, two, 3, SHELL), "empty chamber");
        assertNull(HeldRounds.seated(0, MagContents.EMPTY, 0, null));
    }

    @Test
    void inspectTakesTheChamberedShellOut() {
        ResourceLocation slug = Ids.parse("wflib:12ga/slug"), buck = Ids.parse("wflib:12ga/buck");
        GunState s = new GunState(Optional.empty(), MagContents.of(List.of(new Run(buck, 3)), 1), Optional.of(slug),
                Bolt.READY, SHOTGUN.fireModes().getFirst(), Map.of());
        assertEquals(slug, GunDrawState.carried(s, GunAction.INSPECT, null, true, () -> SHELL), "mixed load");
        assertEquals(buck, GunDrawState.carried(s, GunAction.UNLOAD, null, true, () -> SHELL), "unload: the tube");
        assertEquals(SHELL, GunDrawState.carried(s, GunAction.LOAD_LOOP, SHELL, true, () -> null));
        assertNull(GunDrawState.carried(s, GunAction.INSPECT, null, false, () -> SHELL));
        GunState open = s.withChamber(Optional.empty(), Bolt.READY);
        assertEquals(buck, GunDrawState.carried(open, GunAction.INSPECT, null, true, () -> SHELL));
        assertEquals(SHELL, GunDrawState.carried(open.withInternal(MagContents.EMPTY), GunAction.INSPECT, null, true,
                () -> SHELL));
    }

    @org.junit.jupiter.api.io.TempDir
    Path dir;

    @Test
    void extractorOnlyStrokesWithSomethingToPushOut() throws java.io.IOException {
        GunDef d = CylinderTest.revolver(dir);
        GunState topUp = internal(d, 2), fired = topUp.withSpent(2);
        assertFalse(GunDrawState.ejects(d, topUp, GunAction.LOAD_START, false), "live cartridges only");
        assertTrue(GunDrawState.ejects(d, fired, GunAction.LOAD_START, false));
        assertTrue(GunDrawState.ejects(d, topUp, GunAction.UNLOAD, false), "unload throws the live ones");
        assertFalse(GunDrawState.ejects(d, topUp, GunAction.UNLOAD, true), "taken out by hand");
        assertFalse(GunDrawState.ejects(d, internal(d, 0), GunAction.UNLOAD, false));
        assertFalse(GunDrawState.ejects(d, fired, GunAction.INSPECT, false));
        assertFalse(GunDrawState.ejects(RIFLE, internal(RIFLE, 1), GunAction.UNLOAD, false));
        GunRig.Drawn drawn = new GunRig.Drawn();
        drawn.extract(GunAction.LOAD_START, true);
        drawn.extract(GunAction.LOAD_START, false);
        assertTrue(drawn.extracts, "cases committed server-side mid stroke: stroke finishes");
        drawn.extract(GunAction.LOAD_LOOP, false);
        assertFalse(drawn.extracts);
    }

    @Test
    void followersDroppedForAnotherGunOrHolder() {
        GunRig.Drawn d = new GunRig.Drawn();
        Object a = new Object(), b = new Object();
        assertTrue(d.follow(a, 1, GunAction.IDLE));
        d.drumShown = 2;
        d.drumRate = 1;
        d.gateShown = 1;
        d.extracts = true;
        assertFalse(d.follow(a, 1, GunAction.IDLE));
        assertEquals(2, d.drumShown);
        assertTrue(d.follow(b, 1, GunAction.IDLE), "another gun");
        assertTrue(Float.isNaN(d.drumShown) && d.drumRate == 0 && d.gateShown == 0 && !d.extracts);
        assertTrue(d.follow(b, 2, GunAction.IDLE), "another holder (spectating)");
        assertTrue(d.follow(b, 2, GunAction.DRAW), "an identical gun drawn");
        assertFalse(d.follow(b, 2, GunAction.DRAW), "same draw");
    }

    @Test
    void cylinderCasesAndRoundsLeaveAtTheEjectStroke() throws java.io.IOException {
        GunDef d = CylinderTest.revolver(dir);
        float eject = d.effects().ejectDelay();
        GunState s = internal(d, 1).withSpent(3);
        assertEquals(3, GunDrawState.cases(d, s, null, 0));
        for (GunAction a : new GunAction[]{GunAction.LOAD_START, GunAction.UNLOAD}) {
            assertEquals(3, GunDrawState.cases(d, s, a, eject - 0.05F), a + " before the stroke");
            assertEquals(0, GunDrawState.cases(d, s, a, eject), a + " past it");
        }
        assertEquals(0, GunDrawState.cases(d, s, GunAction.LOAD_LOOP, 0));
        assertFalse(GunDrawState.unloaded(d, GunAction.UNLOAD, eject - 0.05F, false));
        assertTrue(GunDrawState.unloaded(d, GunAction.UNLOAD, eject, false), "live rounds leave too");
        assertFalse(GunDrawState.unloaded(d, GunAction.UNLOAD, eject, true), "taken out by hand");
        assertFalse(GunDrawState.unloaded(d, GunAction.LOAD_START, eject, false));
        assertFalse(GunDrawState.unloaded(RIFLE, GunAction.UNLOAD, 9, false));
        assertFalse(ChamberView.eligible(d), "a cylinder shows its own chambers");
        assertTrue(ChamberView.eligible(RIFLE));
    }

    /** loadStart + charge on an empty magwell: the server seats the magazine after the stroke. */
    @Test
    void chargeChambersTheIncomingMagazinesTopRound() {
        MagIncoming in = new MagIncoming(DRUM, 100, BALL);
        GunState bare = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                MAGGUN.fireModes().getFirst(), Map.of());
        GunDrawState.Plan p = plan(MAGGUN, bare, GunAction.CHARGE, feed(false, true, false, in, NONE));
        assertTrue(p.md().incoming());
        assertEquals(BALL, p.next());
        // an empty magazine still seated until the commit
        assertEquals(BALL, plan(MAGGUN, seated(MAGGUN, box(0)), GunAction.CHARGE, feed(false, true, false, in, NONE))
                .next());
        // committed: the seated one feeds, whatever is left of the prediction
        assertEquals(BALL, plan(MAGGUN, seated(MAGGUN, box(7)), GunAction.CHARGE, feed(false, true, false, null, NONE))
                .next());
        ResourceLocation other = Ids.parse("matest:other");
        // a charge clip drops no magazine
        assertEquals(BALL, GunDrawState.plan(MAGGUN, seated(MAGGUN, box(7)), GunAction.CHARGE,
                feed(false, true, false, new MagIncoming(DRUM, 5, other), NONE), true, false, false).next());
        // no reload running: nothing to chamber
        assertNull(plan(MAGGUN, bare, GunAction.IDLE, feed(false, false, false, in, NONE)).next());
    }

    /** The whole path: that round is what {@link ChamberView} pushes home on the forward stroke. */
    @Test
    void theIncomingRoundIsDrawnOnTheForwardStroke() {
        ChamberView view = new ChamberView();
        ChamberView.Shown shown = null;
        for (float[] frame : new float[][]{{0, 0}, {0.1F, 0.05F}, {0.2F, 0.09F}, {0.3F, 0.05F}}) {
            shown = view.step(new ChamberView.In(GunAction.CHARGE, frame[0], ChamberView.Content.NONE, null,
                    GunDrawState.next(null, true, new MagIncoming(DRUM, 30, BALL)), BALL, null, frame[1], false,
                    0.057F, 0.07F));
        }
        assertEquals(ChamberView.Content.LIVE, shown.content());
        assertEquals(BALL, shown.round());
    }

    @Test
    void magCheckAndInspectShowTheSeatedCount() {
        for (GunAction a : new GunAction[]{GunAction.MAG_CHECK, GunAction.INSPECT}) {
            for (int n : new int[]{0, 1, 2, 30}) {
                MagRef m = box(n);
                GunDrawState.Plan p = plan(MAGGUN, seated(MAGGUN, m), a, feed(false, false, false, DRUM_IN, NONE));
                assertEquals(m, p.mag());
                assertEquals(BOX, p.md().def());
                assertFalse(p.md().incoming());
                assertFalse(p.drop());
                assertEquals(n, p.md().rounds());
                assertEquals(n, p.shown());
            }
        }
    }
}
