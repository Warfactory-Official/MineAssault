package com.wf.mineassault.view;

import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagIncoming;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.barrel.api.BarrelState;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GunDrawStateTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")),
            ns -> false));
    static final GunDef MAGGUN = C.guns().get(ResourceLocation.parse("matestg:magtest"));
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));
    static final GunDef SHOTGUN = C.guns().get(ResourceLocation.parse("matestg:shotgun"));
    static final MagazineDef BOX = C.magazines().get(ResourceLocation.parse("matest:mag_box"));
    static final MagazineDef DRUM = C.magazines().get(ResourceLocation.parse("matest:mag_drum"));
    static final ResourceLocation BALL = ResourceLocation.parse("wflib:5.56x45/ball");
    static final ResourceLocation SHELL = ResourceLocation.parse("matest:shell");
    static final ResourceLocation GRENADE = ResourceLocation.parse("matest:r40mm");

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
    }

    @Test
    void underbarrelNotSelectedLoadAsksHostForRound() {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount m = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(ResourceLocation.parse("matest:underbarrel")))),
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
        assertEquals(ResourceLocation.parse("matest:underbarrel"), def[0].id());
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
        Mount m = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(ResourceLocation.parse("matest:underbarrel")))),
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
}
