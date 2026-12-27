package com.wf.mineassault.gun;

import com.wf.mineassault.gun.ActionAdmission.*;
import com.wf.mineassault.gun.GunActions.Kind;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.magazine.api.MagContents;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static com.wf.mineassault.gun.GunLogicTest.gun;
import static com.wf.mineassault.gun.GunLogicTest.withMag;
import static org.junit.jupiter.api.Assertions.*;

class ActionAdmissionTest {
    static final class Fake implements ActionAdmission.Facts {
        boolean offhandEmpty = true, spare;
        int accepted = 10, bestSlot = 3, kit = -1, cellSlot = -1;
        Service.Pick pick;

        @Override
        public boolean offhandEmpty() {
            return offhandEmpty;
        }

        @Override
        public int acceptedRounds(GunDef def) {
            return accepted;
        }

        @Override
        public int magazineSlot(GunDef def, GunState s, int magSlot) {
            return magSlot >= 0 ? magSlot : bestSlot;
        }

        @Override
        public int cellSlot(GunDef def, GunState s) {
            return cellSlot;
        }

        @Override
        public MagRef magazine(int slot) {
            return new MagRef(GunLogicTest.MAG, mag(1, BALL, 7));
        }

        @Override
        public Service.Pick servicePick(GunDef def, GunState s) {
            return pick;
        }

        @Override
        public int cleaningKit() {
            return kit;
        }

        @Override
        public boolean spareBarrel(GunDef def) {
            return spare;
        }
    }

    @Nullable
    static ActionAdmission.Plan plan(Kind k, GunDef d, GunState s, @Nullable GunAction running, Fake f, int slot) {
        return ActionAdmission.plan(k, Underbarrel.armed(d, s), running, f, slot);
    }

    static GunState empty(GunDef d) {
        return withMag(d, MagContents.EMPTY).withMag(Optional.empty());
    }

    @Test
    void magazineReloadSwapsInTheRequestedOrBestFittingSlot() {
        GunDef d = gun("matestg:pistol");
        Swap best = assertInstanceOf(Swap.class, plan(Kind.RELOAD, d, empty(d), null, new Fake(), -1));
        assertEquals(3, best.slot());
        assertEquals(7, best.incoming().contents().total());
        assertEquals(5, assertInstanceOf(Swap.class, plan(Kind.RELOAD, d, empty(d), null, new Fake(), 5)).slot());
        Fake none = new Fake();
        none.bestSlot = -1;
        assertNull(plan(Kind.RELOAD, d, empty(d), null, none, -1));
    }

    @Test
    void internalFeedLoadsPerRoundLoopsFromRoomAndStock() {
        GunDef d = gun("matestg:shotgun");
        Fake f = new Fake();
        f.accepted = 2;
        assertEquals(2, assertInstanceOf(Load.class, plan(Kind.RELOAD, d, empty(d), null, f, -1)).loops());
        f.accepted = 0;
        assertNull(plan(Kind.RELOAD, d, empty(d), null, f, -1));
    }

    /** Authored loadStartEmpty + empty chamber: first round chambered by hand, the rest loop into the tube. */
    @Test
    void emptyChamberLoadsTheChamberFirst() {
        GunDef d = gun("matestg:shotgun").withAnimations(ActionClockTest.clips(GunAction.LOAD_START, 0.2F,
                GunAction.LOAD_START_EMPTY, 1.5F, GunAction.LOAD_LOOP, 0.25F), Map.of(), Map.of());
        Fake f = new Fake();
        f.accepted = 3;
        Load empty = assertInstanceOf(Load.class, plan(Kind.RELOAD, d, empty(d), null, f, -1));
        assertTrue(empty.chamber());
        assertEquals(2, empty.loops());
        Load chambered = assertInstanceOf(Load.class, plan(Kind.RELOAD, d,
                empty(d).withChamber(Optional.of(BALL), Bolt.READY), null, f, -1));
        assertFalse(chambered.chamber());
        assertEquals(3, chambered.loops());
        assertInstanceOf(StopLoad.class, plan(Kind.RELOAD, d, empty(d), GunAction.LOAD_START_EMPTY, f, -1));
    }

    @Test
    void jammedReloadUnjams() {
        GunDef d = gun("matestg:pistol");
        GunState jam = empty(d).withChamber(Optional.of(BALL), Bolt.JAMMED);
        Clip c = assertInstanceOf(Clip.class, plan(Kind.RELOAD, d, jam, null, new Fake(), -1));
        assertEquals(Kind.UNJAM, c.kind());
        assertEquals(GunAction.UNJAM, c.clip());
    }

    @Test
    void reloadDuringAPerRoundLoadStopsItBulkLoadRefuses() {
        GunDef shotgun = gun("matestg:shotgun");
        assertInstanceOf(StopLoad.class, plan(Kind.RELOAD, shotgun, empty(shotgun), GunAction.LOAD_LOOP, new Fake(), -1));
        assertInstanceOf(StopLoad.class, plan(Kind.RELOAD, shotgun, empty(shotgun), GunAction.LOAD_START, new Fake(), -1));
        GunDef rifle = gun("matestg:rifle");
        GunState under = UnderbarrelTest.fitted(rifle).withUnder(true);
        assertNull(ActionAdmission.plan(Kind.RELOAD, Underbarrel.armed(rifle, under), GunAction.LOAD_START, new Fake(), -1),
                "underbarrel: perRound false");
    }

    @Test
    void disposableNeitherReloadsNorUnloads() {
        GunDef d = gun("matestg:disposable");
        GunState s = GunLogicTest.internal(d, MagContents.EMPTY);
        assertNull(plan(Kind.RELOAD, d, s, null, new Fake(), -1));
        assertNull(plan(Kind.UNLOAD, d, s, null, new Fake(), -1));
    }

    @Test
    void unloadNeedsSomethingToUnload() {
        GunDef d = gun("matestg:pistol");
        assertNull(plan(Kind.UNLOAD, d, empty(d), null, new Fake(), -1));
        assertEquals(GunAction.UNLOAD, assertInstanceOf(Clip.class,
                plan(Kind.UNLOAD, d, withMag(d, mag(1, BALL, 3)), null, new Fake(), -1)).clip());
    }

    @Test
    void emptyBeltBoxUnloadsWithoutTheBelt() {
        List<GunDef.Segment> whole = List.of(new GunDef.Segment("unload", 0, 3, 1));
        GunDef plain = gun("matestg:lmg").withAnimations(Map.of(GunAction.UNLOAD, whole));
        GunDef d = plain.withAnimations(Map.of(GunAction.UNLOAD, whole,
                GunAction.UNLOAD_EMPTY, List.of(new GunDef.Segment("box", 0, 1, 1))));
        MagRef dry = new MagRef(GunLogicTest.item("matest:belt100"), MagContents.EMPTY);
        MagRef fed = dry.with(mag(1, BALL, 3));
        assertEquals(new Clip(Kind.UNLOAD, GunAction.UNLOAD_EMPTY, 20), unload(d, dry));
        assertEquals(new Clip(Kind.UNLOAD, GunAction.UNLOAD, 60), unload(d, fed));
        assertEquals(GunAction.UNLOAD, unload(plain, dry).clip(), "not authored");
    }

    private static Clip unload(GunDef d, MagRef seated) {
        return assertInstanceOf(Clip.class,
                plan(Kind.UNLOAD, d, empty(d).withMag(Optional.of(seated)), null, new Fake(), -1));
    }

    @Test
    void modeNeedsTwoModesCycleNeedsManualAction() {
        GunDef pistol = gun("matestg:pistol");
        assertEquals(GunAction.MODE_SWITCH, assertInstanceOf(Clip.class,
                plan(Kind.MODE, pistol, empty(pistol), null, new Fake(), -1)).clip());
        assertNull(plan(Kind.CYCLE, pistol, empty(pistol), null, new Fake(), -1));
        GunDef shotgun = gun("matestg:shotgun");
        assertNull(plan(Kind.MODE, shotgun, empty(shotgun), null, new Fake(), -1));
        assertInstanceOf(Clip.class, plan(Kind.CYCLE, shotgun, empty(shotgun), null, new Fake(), -1));
    }

    @Test
    void chargeIsAdHocOnEveryNonManualAction() {
        GunDef pistol = gun("matestg:pistol");
        assertEquals(GunAction.CHARGE, assertInstanceOf(Clip.class,
                plan(Kind.CHARGE, pistol, empty(pistol), null, new Fake(), -1)).clip());
        GunDef shotgun = gun("matestg:shotgun");
        assertNull(plan(Kind.CHARGE, shotgun, empty(shotgun), null, new Fake(), -1));
    }

    @Test
    void barrelNeedsModularBarrelAndSpare() {
        GunDef lmg = gun("matestg:lmg");
        assertTrue(lmg.maintenance().modularBarrel());
        Fake f = new Fake();
        assertNull(plan(Kind.BARREL, lmg, empty(lmg), null, f, -1));
        f.spare = true;
        assertEquals(GunAction.BARREL_CHANGE, assertInstanceOf(Clip.class,
                plan(Kind.BARREL, lmg, empty(lmg), null, f, -1)).clip());
    }

    @Test
    void offHandJobsNeedAnEmptyOffHand() {
        GunDef d = gun("matestg:rifle");
        Fake f = new Fake();
        f.pick = new Service.Pick(PartRole.BOLT_GROUP, 4, 0.2F, 0.9F);
        Job j = assertInstanceOf(Job.class, plan(Kind.SERVICE, d, empty(d), null, f, -1));
        assertEquals(4, j.slot());
        assertEquals(PartRole.BOLT_GROUP, j.role());
        f.offhandEmpty = false;
        assertNull(plan(Kind.SERVICE, d, empty(d), null, f, -1));
        f.kit = 2;
        assertNull(plan(Kind.CLEAN, d, empty(d), null, f, -1));
    }

    @Test
    void armedUnderbarrelRefusesHostOnlyJobs() {
        GunDef rifle = gun("matestg:rifle");
        Underbarrel.Armed under = Underbarrel.armed(rifle, UnderbarrelTest.fitted(rifle).withUnder(true));
        Fake f = new Fake();
        f.pick = new Service.Pick(PartRole.BOLT_GROUP, 4, 0.2F, 0.9F);
        f.spare = true;
        f.kit = 2;
        for (Kind k : new Kind[]{Kind.SERVICE, Kind.CLEAN, Kind.BARREL}) {
            assertNull(ActionAdmission.plan(k, under, null, f, -1), k.name());
        }
    }
}
