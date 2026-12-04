package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShotSchedulerTest {
    static final ResourceLocation BALL = ResourceLocation.parse("wflib:5.56x45/ball");
    static final GunDef RIFLE = KeyLogicTest.gun("rifle");
    static final GunDef PISTOL = KeyLogicTest.gun("pistol");

    static GunState loaded(GunDef def, GunDef.FireMode mode, int rounds) {
        MagContents c = rounds == 0 ? MagContents.EMPTY : MagContents.of(List.of(new Run(BALL, rounds)), 1);
        return GunLogic.chamberIfEmpty(def, new GunState(Optional.of(new MagRef(KeyLogicTest.MAG, c)),
                MagContents.EMPTY, Optional.empty(), Bolt.READY, mode, Map.of()));
    }

    static final class Rec implements ShotScheduler.Sink {
        final List<Boolean> dry = new ArrayList<>();
        final List<ShotScheduler.Fired> fired = new ArrayList<>();
        int misfired;
        int misfireAt = -1;
        int calls;

        @Override
        public long seed(int index) {
            return 7 + index;
        }

        @Override
        public GunLogic.Shot fire(GunDef w, GunState s, long seed) {
            GunLogic.Shot sh = GunLogic.fire(w, s, 0, seed, false);
            return sh != null && calls++ == misfireAt ? new GunLogic.Shot(sh.round(), s, true) : sh;
        }

        @Override
        public FireShot.Shot sample(float sub, GunState s, GunLogic.Shot sh) {
            return new FireShot.Shot(sub, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        @Override
        public void dry(GunState s, boolean first) {
            dry.add(first);
        }

        @Override
        public void misfired() {
            misfired++;
        }

        @Override
        public void fired(ShotScheduler.Fired f) {
            fired.add(f);
        }
    }

    /** Ticks {@code from..to} with the trigger down; shots per tick. */
    static List<Integer> hold(ShotScheduler sch, Rec rec, GunDef def, GunState s, int from, int to) {
        List<Integer> per = new ArrayList<>();
        for (long t = from; t <= to; t++) {
            per.add(sch.tick(true, false, t, def, s, rec).shots().size());
        }
        return per;
    }

    static int sum(List<Integer> l) {
        return l.stream().mapToInt(Integer::intValue).sum();
    }

    @Test
    void semiOneShotPerPress() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 1, 6)));
        assertTrue(sch.tick(false, false, 7, RIFLE, s, rec).shots().isEmpty());
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 8, 12)));
    }

    @Test
    void burstFiresBurstPerPressAtTheModeInterval() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(PISTOL, GunDef.FireMode.BURST, 30);
        List<Integer> per = hold(sch, rec, PISTOL, s, 1, 12);
        assertEquals(2, PISTOL.burst());
        assertEquals(List.of(1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0), per, "400 rpm = 3 ticks");
    }

    @Test
    void autoAccumulatesFractionalIntervalsAcrossTicks() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.AUTO, 30);
        List<Integer> per = hold(sch, rec, RIFLE, s, 1, 10);
        double interval = 1200.0 / 750;
        int expect = (int) Math.ceil(10 / interval);
        assertEquals(expect, sum(per));
        assertEquals(List.of(1, 1, 0, 1, 1, 0, 1, 0, 1, 1), per);
        for (ShotScheduler.Fired f : rec.fired) {
            assertTrue(f.sub() >= 0 && f.sub() < 1);
        }
        assertEquals(0, rec.fired.get(0).sub());
        assertEquals((float) (interval - 1), rec.fired.get(1).sub(), 1e-5);
    }

    @Test
    void fastRateBatchesShotsIntoOnePacketUpToTheCap() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunDef fast = RIFLE.withCycle(new GunDef.Cycle(Map.of(GunDef.FireMode.AUTO, 60000F), 0, 0, 0));
        GunState s = loaded(fast, GunDef.FireMode.AUTO, 30);
        ShotScheduler.Result r = sch.tick(true, false, 1, fast, s, rec);
        assertEquals(FireShot.MAX_SHOTS, r.shots().size());
        assertEquals(FireShot.MAX_SHOTS, rec.fired.size());
        assertEquals(30 - FireShot.MAX_SHOTS, GunLogic.roundsLeft(fast, r.state()));
    }

    @Test
    void misfireHaltsUntilNextPress() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        rec.misfireAt = 1;
        GunState s = loaded(RIFLE, GunDef.FireMode.AUTO, 30);
        List<Integer> per = hold(sch, rec, RIFLE, s, 1, 10);
        assertEquals(2, sum(per), "fired shot + the misfire itself");
        assertEquals(1, rec.fired.size());
        assertEquals(1, rec.misfired);
        assertTrue(sch.tick(false, false, 11, RIFLE, s, rec).shots().isEmpty());
        rec.misfireAt = -1;
        assertEquals(1, sch.tick(true, false, 12, RIFLE, s, rec).shots().size());
    }

    @Test
    void misfireLeavesTheStateAtTheLastFiredShot() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        rec.misfireAt = 0;
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        ShotScheduler.Result r = sch.tick(true, false, 1, RIFLE, s, rec);
        assertEquals(1, r.shots().size());
        assertEquals(s, r.state());
        assertTrue(rec.fired.isEmpty());
    }

    @Test
    void dryFirePlaysOnPressOnly() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState empty = loaded(RIFLE, GunDef.FireMode.AUTO, 0);
        List<Integer> per = hold(sch, rec, RIFLE, empty, 1, 3);
        assertEquals(List.of(0, 0, 0), per);
        assertEquals(List.of(true, false, false), rec.dry);
        Rec semi = new Rec();
        ShotScheduler sch2 = new ShotScheduler();
        hold(sch2, semi, RIFLE, loaded(RIFLE, GunDef.FireMode.SEMI, 0), 1, 3);
        assertEquals(List.of(true), semi.dry, "semi: burst ended, held trigger stays silent");
    }

    @Test
    void emptyResultCarriesNoState() {
        ShotScheduler sch = new ShotScheduler();
        ShotScheduler.Result r = sch.tick(false, false, 1, RIFLE, loaded(RIFLE, GunDef.FireMode.AUTO, 30), new Rec());
        assertTrue(r.shots().isEmpty());
        assertNull(r.state());
        assertFalse(r.cancelSprint());
    }

    @Test
    void sprintRefusesThePullButKeepsThePress() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        ShotScheduler.Result r = sch.tick(true, true, 1, RIFLE, s, rec);
        assertTrue(r.cancelSprint());
        assertTrue(r.shots().isEmpty());
        assertEquals(1, sch.tick(true, false, 2, RIFLE, s, rec).shots().size());
    }

    @Test
    void equipNeedsAFreshPress() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        sch.equip();
        assertEquals(0, sum(hold(sch, rec, RIFLE, s, 1, 3)));
        sch.tick(false, false, 4, RIFLE, s, rec);
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 5, 7)));
    }

    @Test
    void floorDropsOwedShotsOfAnIdlePeriod() {
        ShotScheduler sch = new ShotScheduler();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.AUTO, 30);
        sch.tick(false, false, 1, RIFLE, s, rec);
        sch.floor(50);
        ShotScheduler.Result r = sch.tick(true, false, 50, RIFLE, s, rec);
        assertEquals(1, r.shots().size());
        assertEquals(0, r.shots().getFirst().subTick());
    }
}
