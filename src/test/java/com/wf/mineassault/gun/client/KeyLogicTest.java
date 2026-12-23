package com.wf.mineassault.gun.client;

import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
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

import static org.junit.jupiter.api.Assertions.*;

class KeyLogicTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(),
            Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final Holder<Item> MAG = magItem();

    static Holder<Item> magItem() {
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        return Holder.direct(new PackMagazineItem(C.magazines().get(Ids.parse("matest:stanag"))));
    }

    static GunDef gun(String id) {
        return C.guns().get(Ids.parse("matestg:" + id));
    }

    static GunState state(GunDef def, boolean mag, Bolt bolt) {
        return new GunState(mag ? Optional.of(new MagRef(MAG, MagContents.EMPTY)) : Optional.empty(),
                MagContents.EMPTY, Optional.empty(), bolt, def.fireModes().getFirst(), Map.of());
    }

    static final class Fake implements KeyLogic.Facts {
        boolean offhandEmpty = true, choosable, spare, underMotions;
        int accepted = 10, magSlot = 3, cellSlot = -1;
        Service.Pick pick;

        @Override
        public boolean offhandEmpty() {
            return offhandEmpty;
        }

        @Override
        public boolean magChoosable(Underbarrel.Armed armed) {
            return choosable;
        }

        @Override
        public int acceptedRounds(GunDef def) {
            return accepted;
        }

        @Override
        public int magazineSlot(GunDef def, GunState s, int slot) {
            return slot >= 0 ? slot : magSlot;
        }

        @Override
        public int cellSlot(GunDef def, GunState s) {
            return cellSlot;
        }

        @Override
        public Service.Pick servicePick(GunDef def, GunState s) {
            return pick;
        }

        @Override
        public MagRef magazine(int slot) {
            return new MagRef(MAG, MagContents.EMPTY);
        }

        @Override
        public int cleaningKit() {
            return -1;
        }

        @Override
        public boolean spareBarrel(GunDef def) {
            return spare;
        }

        @Override
        public boolean underMotions() {
            return underMotions;
        }
    }

    static KeyLogic begin(GunDef def, GunState s, GunAction act, boolean blocked, float now, Fake f) {
        KeyLogic k = new KeyLogic();
        k.begin(def, s, act, blocked, now, f);
        return k;
    }

    @Test
    void magazineTapReloadsFromInventorySlotAndSpendsFree() {
        GunDef d = gun("pistol");
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake());
        KeyLogic.Start r = assertInstanceOf(KeyLogic.Start.class, k.reloadClick(false));
        assertEquals(3, assertInstanceOf(ActionAdmission.Swap.class, r.plan()).slot());
        assertFalse(k.free());
        assertNull(k.reloadClick(false));
    }

    @Test
    void noMagazineInInventoryRefusesAndKeepsFree() {
        GunDef d = gun("pistol");
        Fake f = new Fake();
        f.magSlot = -1;
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, f);
        assertNull(k.reloadClick(false));
        assertTrue(k.free());
    }

    @Test
    void blockedOrBusyDoesNothing() {
        GunDef d = gun("pistol");
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, true, 1F, new Fake());
        assertNull(k.reloadClick(true));
        assertNull(k.unload());
        KeyLogic b = begin(d, state(d, true, Bolt.READY), GunAction.RELOAD_TACTICAL, false, 1F, new Fake());
        assertNull(b.reloadClick(false));
        assertNull(b.inspect());
    }

    @Test
    void reloadDuringLoadLoopStopsLoadEvenWhenNotFree() {
        GunDef d = gun("shotgun");
        KeyLogic k = begin(d, state(d, false, Bolt.READY), GunAction.LOAD_LOOP, false, 1F, new Fake());
        assertInstanceOf(ActionAdmission.StopLoad.class,
                assertInstanceOf(KeyLogic.Start.class, k.reloadClick(false)).plan());
        assertFalse(k.free());
        KeyLogic blocked = begin(d, state(d, false, Bolt.READY), GunAction.LOAD_LOOP, true, 1F, new Fake());
        assertNull(blocked.reloadClick(true));
    }

    @Test
    void jamUnjamsAndWheelPickIgnoresJam() {
        GunDef d = gun("pistol");
        GunState jam = state(d, true, Bolt.JAMMED);
        assertEquals(GunAction.UNJAM, assertInstanceOf(ActionAdmission.Clip.class,
                assertInstanceOf(KeyLogic.Start.class, begin(d, jam, null, false, 1F, new Fake()).reloadClick(false))
                        .plan()).clip());
        assertNull(begin(d, jam, null, false, 1F, new Fake()).wheelPick(2));
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake());
        assertEquals(2, assertInstanceOf(ActionAdmission.Swap.class, k.wheelPick(2).plan()).slot());
        assertNull(begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake()).wheelPick(-1));
    }

    @Test
    void holdReloadOpensWheelOnlyAfterHoldAndTapReloadsOnRelease() {
        GunDef d = gun("pistol");
        Fake f = new Fake();
        f.choosable = true;
        GunState s = state(d, true, Bolt.READY);
        KeyLogic k = begin(d, s, null, false, 10F, f);
        assertNull(k.reloadClick(false));
        assertTrue(k.free());
        k.begin(d, s, null, false, 10F + MagSelect.HOLD_S / 2, f);
        assertNull(k.reloadHeld(true));
        k.begin(d, s, null, false, 10F + MagSelect.HOLD_S + 0.05F, f);
        assertInstanceOf(KeyLogic.OpenWheel.class, k.reloadHeld(true));
        assertTrue(k.free());
        k.spend();
        assertNull(k.reloadHeld(false));

        KeyLogic t = begin(d, s, null, false, 10F, f);
        t.reloadClick(false);
        t.begin(d, s, null, false, 10.05F, f);
        assertInstanceOf(KeyLogic.Start.class, t.reloadHeld(false));
        assertFalse(t.free());
    }

    @Test
    void oneStartedActionPerTick() {
        GunDef d = gun("pistol");
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake());
        assertEquals(GunAction.UNLOAD, k.unload());
        assertFalse(k.mode());
        assertNull(k.inspect());
        assertFalse(k.attachments());
        assertNull(k.unload());
    }

    @Test
    void unloadNeedsSomethingToUnload() {
        GunDef d = gun("pistol");
        assertNull(begin(d, state(d, false, Bolt.READY), null, false, 1F, new Fake()).unload());
    }

    @Test
    void modeSwitchPendsSelectorUntilSyncedOrDeadline() {
        GunDef d = gun("pistol");
        GunState s = state(d, true, Bolt.READY);
        KeyLogic k = begin(d, s, null, false, 1F, new Fake());
        assertTrue(k.mode());
        GunDef.FireMode next = d.fireModes().get(1);
        assertEquals(next, k.selectorMode(s, 1.1F));
        assertEquals(next, k.selectorMode(s, 1.2F));
        assertEquals(next, k.selectorMode(s.withMode(next), 1.3F));
        assertEquals(s.mode(), k.selectorMode(s.withMode(next).withMode(s.mode()), 1.3F));
    }

    @Test
    void modeSwitchDeadlineReleasesSelector() {
        GunDef d = gun("pistol");
        GunState s = state(d, true, Bolt.READY);
        KeyLogic k = begin(d, s, null, false, 1F, new Fake());
        assertTrue(k.mode());
        assertEquals(s.mode(), k.selectorMode(s, 100F));
    }

    @Test
    void singleModeGunHasNoModeSwitch() {
        GunDef d = gun("shotgun");
        assertFalse(begin(d, state(d, false, Bolt.READY), null, false, 1F, new Fake()).mode());
    }

    @Test
    void spentManualGunAutoCyclesOnceUntilBoltLeavesSpentOrDeadline() {
        GunDef d = gun("shotgun");
        GunState spent = state(d, false, Bolt.SPENT);
        KeyLogic k = begin(d, spent, null, false, 1F, new Fake());
        assertTrue(k.cycle(false, true));
        k.begin(d, spent, null, false, 1.1F, new Fake());
        assertFalse(k.cycle(false, true));
        assertTrue(k.cycle(true, true));
        k.begin(d, spent, null, false, 99F, new Fake());
        assertTrue(k.cycle(false, true));
        k.begin(d, state(d, false, Bolt.READY), null, false, 99.1F, new Fake());
        assertFalse(k.cycle(false, true));
    }

    @Test
    void autoCycleOffNeedsKeyAndBusyActionBlocksAuto() {
        GunDef d = gun("shotgun");
        GunState spent = state(d, false, Bolt.SPENT);
        assertFalse(begin(d, spent, null, false, 1F, new Fake()).cycle(false, false));
        assertTrue(begin(d, spent, null, false, 1F, new Fake()).cycle(true, false));
        assertFalse(begin(d, spent, GunAction.INSPECT, false, 1F, new Fake()).cycle(false, true));
        GunDef pistol = gun("pistol");
        assertTrue(begin(pistol, state(pistol, true, Bolt.SPENT), null, false, 1F, new Fake()).cycle(true, true));
    }

    @Test
    void serviceNeedsPickEmptyOffhandAndFree() {
        GunDef d = gun("rifle");
        Fake f = new Fake();
        assertNull(begin(d, state(d, true, Bolt.READY), null, false, 1F, f).service());
        f.pick = new Service.Pick(null, 0, 0, 1);
        f.offhandEmpty = false;
        assertNull(begin(d, state(d, true, Bolt.READY), null, false, 1F, f).service());
    }

    @Test
    void underSwitchNeedsFittedUnderbarrel() {
        GunDef d = gun("pistol");
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake());
        assertFalse(k.underSwitch());
        assertFalse(k.underPending());
        assertTrue(k.free());
    }

    @Test
    void pendingUnderbarrelSwitchHoldsKeysUntilSynced() {
        GunDef d = gun("rifle");
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount ub = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(
                Ids.parse("matest:underbarrel")))), 0, 0, Map.of());
        GunState s = state(d, true, Bolt.READY).withAttachments(Map.of(Slot.GRIP, ub));
        KeyLogic k = begin(d, s, null, false, 1F, new Fake());
        assertTrue(k.underSwitch());
        k.tickUnder(s, 1.05F);
        k.begin(d, s, null, false, 1.05F, new Fake());
        assertFalse(k.free());
        k.tickUnder(s.withUnder(true), 1.1F);
        k.begin(d, s.withUnder(true), null, false, 1.1F, new Fake());
        assertTrue(k.free());
    }

    @Test
    void inspectClipFollowsLoadedAndMagazineState() {
        GunDef d = gun("pistol");
        assertEquals(GunAction.INSPECT_UNLOADED_EMPTY,
                begin(d, state(d, false, Bolt.READY), null, false, 1F, new Fake()).inspect().clip());
        KeyLogic.Inspect i = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake()).inspect();
        assertEquals(GunAction.INSPECT_EMPTY, i.clip());
        assertFalse(i.under());
        GunDef sg = gun("shotgun");
        assertEquals(GunAction.INSPECT_EMPTY,
                begin(sg, state(sg, false, Bolt.READY), null, false, 1F, new Fake()).inspect().clip());
        Fake f = new Fake();
        f.underMotions = true;
        assertTrue(begin(d, state(d, true, Bolt.READY), null, false, 1F, f).inspect().under());
    }

    @Test
    void attachmentsOnlyWhenIdleAndFree() {
        GunDef d = gun("pistol");
        GunState s = state(d, true, Bolt.READY);
        assertTrue(begin(d, s, null, false, 1F, new Fake()).attachments());
        assertFalse(begin(d, s, GunAction.INSPECT, false, 1F, new Fake()).attachments());
        assertFalse(begin(d, s, null, true, 1F, new Fake()).attachments());
    }

    @Test
    void plainLightTogglesWithoutMessage() {
        GunDef d = gun("pistol");
        KeyLogic.Light off = KeyLogic.light(d, state(d, true, Bolt.READY));
        assertEquals(1, off.on());
        assertNull(off.messageKey());
        KeyLogic.Light on = KeyLogic.light(d, state(d, true, Bolt.READY).withLight(true));
        assertEquals(0, on.on());
    }

    static GunDef checking(String id) {
        GunDef d = gun(id);
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        a.putAll(d.animations());
        a.put(GunAction.MAG_CHECK, List.of(new GunDef.Segment("clip", 0, 2, 1)));
        return d.withAnimations(a);
    }

    @Test
    void magCheckWithClipAndMagazinePlaysItOnce() {
        GunDef d = checking("pistol");
        KeyLogic k = begin(d, state(d, true, Bolt.READY), null, false, 1F, new Fake());
        assertEquals(KeyLogic.MagCheck.CLIP, k.magCheck());
        assertFalse(k.free());
        assertEquals(KeyLogic.MagCheck.NONE,
                begin(d, state(d, true, Bolt.READY), GunAction.MAG_CHECK, false, 1F, new Fake()).magCheck());
    }

    @Test
    void magCheckWithoutClipMagazineOrIdleShowsAtOnce() {
        GunDef plain = gun("pistol");
        assertEquals(KeyLogic.MagCheck.READOUT,
                begin(plain, state(plain, true, Bolt.READY), null, false, 1F, new Fake()).magCheck());
        GunDef d = checking("pistol");
        assertEquals(KeyLogic.MagCheck.READOUT,
                begin(d, state(d, false, Bolt.READY), null, false, 1F, new Fake()).magCheck());
        assertEquals(KeyLogic.MagCheck.READOUT,
                begin(d, state(d, true, Bolt.READY), GunAction.INSPECT, false, 1F, new Fake()).magCheck());
        assertEquals(KeyLogic.MagCheck.READOUT,
                begin(d, state(d, true, Bolt.READY), null, true, 1F, new Fake()).magCheck());
        GunDef tube = checking("shotgun");
        assertEquals(KeyLogic.MagCheck.READOUT,
                begin(tube, state(tube, false, Bolt.READY), null, false, 1F, new Fake()).magCheck());
    }

    @Test
    void magCheckUnderUnderbarrelShowsAtOnce() {
        GunDef d = checking("rifle");
        ((MappedRegistry<?>) BuiltInRegistries.ITEM).unfreeze();
        Mount ub = new Mount(Holder.direct(new AttachmentItem(C.attachments().get(
                Ids.parse("matest:underbarrel")))), 0, 0, Map.of());
        GunState s = state(d, true, Bolt.READY).withAttachments(Map.of(Slot.GRIP, ub)).withUnder(true);
        assertEquals(KeyLogic.MagCheck.READOUT, begin(d, s, null, false, 1F, new Fake()).magCheck());
    }
}
