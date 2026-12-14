package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.fire.TriggerClock;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class ShotSchedulerTest {
    static final ResourceLocation BALL = Ids.parse("wflib:5.56x45/ball");
    static final GunDef RIFLE = KeyLogicTest.gun("rifle");
    static final GunDef PISTOL = KeyLogicTest.gun("pistol");

    static GunState loaded(GunDef def, GunDef.FireMode mode, int rounds) {
        MagContents c = rounds == 0 ? MagContents.EMPTY : MagContents.of(List.of(new Run(BALL, rounds)), 1);
        return GunLogic.chamberIfEmpty(def, new GunState(Optional.of(new MagRef(KeyLogicTest.MAG, c)),
                MagContents.EMPTY, Optional.empty(), Bolt.READY, mode, Map.of()));
    }

    /** Scheduler + its trigger clock, edged per tick as {@code LocalGun} does. */
    static final class Sch {
        final ShotScheduler sch = new ShotScheduler();
        final TriggerClock tc = new TriggerClock();

        ShotScheduler.Result tick(boolean trigger, boolean sprinting, long t, GunDef def, GunState s, Rec rec) {
            Mechanics.Effective eff = def.mechanics().effective(s.mode(), false);
            tc.edge(trigger, t, eff.trigger());
            return sch.tick(trigger, sprinting, t, def, s, eff, tc, false, rec);
        }

        void equip() {
            sch.equip();
            tc.reset();
        }

        void floor(long clock) {
            sch.floor(clock);
        }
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
    static List<Integer> hold(Sch sch, Rec rec, GunDef def, GunState s, int from, int to) {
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
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 1, 6)));
        assertTrue(sch.tick(false, false, 7, RIFLE, s, rec).shots().isEmpty());
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 8, 12)));
    }

    @Test
    void burstFiresBurstPerPressAtTheModeInterval() {
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState s = loaded(PISTOL, GunDef.FireMode.BURST, 30);
        List<Integer> per = hold(sch, rec, PISTOL, s, 1, 12);
        assertEquals(2, PISTOL.burst());
        assertEquals(List.of(1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0), per, "400 rpm = 3 ticks");
    }

    @Test
    void autoAccumulatesFractionalIntervalsAcrossTicks() {
        Sch sch = new Sch();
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
        Sch sch = new Sch();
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
        Sch sch = new Sch();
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
        Sch sch = new Sch();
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
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState empty = loaded(RIFLE, GunDef.FireMode.AUTO, 0);
        List<Integer> per = hold(sch, rec, RIFLE, empty, 1, 3);
        assertEquals(List.of(0, 0, 0), per);
        assertEquals(List.of(true, false, false), rec.dry);
        Rec semi = new Rec();
        Sch sch2 = new Sch();
        hold(sch2, semi, RIFLE, loaded(RIFLE, GunDef.FireMode.SEMI, 0), 1, 3);
        assertEquals(List.of(true), semi.dry, "semi: burst ended, held trigger stays silent");
    }

    @Test
    void emptyResultCarriesNoState() {
        Sch sch = new Sch();
        ShotScheduler.Result r = sch.tick(false, false, 1, RIFLE, loaded(RIFLE, GunDef.FireMode.AUTO, 30), new Rec());
        assertTrue(r.shots().isEmpty());
        assertNull(r.state());
        assertFalse(r.cancelSprint());
    }

    @Test
    void sprintRefusesThePullButKeepsThePress() {
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        ShotScheduler.Result r = sch.tick(true, true, 1, RIFLE, s, rec);
        assertTrue(r.cancelSprint());
        assertTrue(r.shots().isEmpty());
        assertEquals(1, sch.tick(true, false, 2, RIFLE, s, rec).shots().size());
    }

    @Test
    void equipNeedsAFreshPress() {
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.SEMI, 30);
        sch.equip();
        assertEquals(0, sum(hold(sch, rec, RIFLE, s, 1, 3)));
        sch.tick(false, false, 4, RIFLE, s, rec);
        assertEquals(1, sum(hold(sch, rec, RIFLE, s, 5, 7)));
    }

    @Test
    void floorDropsOwedShotsOfAnIdlePeriod() {
        Sch sch = new Sch();
        Rec rec = new Rec();
        GunState s = loaded(RIFLE, GunDef.FireMode.AUTO, 30);
        sch.tick(false, false, 1, RIFLE, s, rec);
        sch.floor(50);
        ShotScheduler.Result r = sch.tick(true, false, 50, RIFLE, s, rec);
        assertEquals(1, r.shots().size());
        assertEquals(0, r.shots().getFirst().subTick());
    }

    static GunDef with(GunDef def, Mechanics.Trigger trigger, int volley) {
        return def.withMechanics(new Mechanics(new Mechanics.Delivery.Round(), trigger,
                volley == 1 ? Map.of() : Map.of(GunDef.FireMode.SEMI, new Mechanics.ModeDef(volley, null, null)),
                null, false, Map.of()));
    }

    @Test
    void pullFiresWhenThePullCompletesAndNotIfReleasedEarly() {
        GunDef da = with(RIFLE, new Mechanics.Trigger.Pull(0.22F), 1);
        GunState s = loaded(da, GunDef.FireMode.SEMI, 30);
        Sch sch = new Sch();
        Rec rec = new Rec();
        assertEquals(List.of(0, 0, 0, 0, 1, 0, 0), hold(sch, rec, da, s, 1, 7), "4.4 ticks after the press");
        assertEquals((float) (1 + 4.4 - 5), rec.fired.getFirst().sub(), 1e-4);
        sch.tick(false, false, 8, da, s, rec);
        assertEquals(List.of(0, 0, 0), hold(sch, rec, da, s, 9, 11));
        sch.tick(false, false, 12, da, s, rec);
        assertEquals(1, rec.fired.size(), "released 3 ticks in: no shot");
    }

    @Test
    void chargeFiresOnReleaseWithItsChargeAndNotUnderMin() {
        GunDef tau = with(RIFLE, new Mechanics.Trigger.Charge(1, 0.25F, 0, 0.2F, 0.5F), 1);
        GunState s = loaded(tau, GunDef.FireMode.SEMI, 30);
        Sch sch = new Sch();
        Rec rec = new Rec();
        assertEquals(0, sum(hold(sch, rec, tau, s, 1, 11)));
        assertEquals(1, sch.tick(false, false, 12, tau, s, rec).shots().size());
        assertEquals(0.55F, rec.fired.getFirst().charge(), 1e-5);
        hold(sch, rec, tau, s, 20, 22);
        assertTrue(sch.tick(false, false, 23, tau, s, rec).shots().isEmpty(), "0.15 < min");
    }

    @Test
    void overchargeFiresHeld() {
        GunDef tau = with(RIFLE, new Mechanics.Trigger.Charge(0.5F, 0, 1, 1, 1), 1);
        GunState s = loaded(tau, GunDef.FireMode.SEMI, 30);
        Sch sch = new Sch();
        Rec rec = new Rec();
        List<Integer> per = hold(sch, rec, tau, s, 1, 25);
        assertEquals(1, sum(per));
        assertEquals(1, per.get(20), "20 ticks after the press");
    }

    @Test
    void windupHoldsTheFirstShotUntilSpunUp() {
        GunDef minigun = with(RIFLE, new Mechanics.Trigger.Windup(0.5F, 0.5F), 1);
        GunState s = loaded(minigun, GunDef.FireMode.AUTO, 30);
        Sch sch = new Sch();
        Rec rec = new Rec();
        List<Integer> per = hold(sch, rec, minigun, s, 1, 12);
        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1), per);
    }

    @Test
    void volleyFiresItsRoundsAtOneSubTick() {
        GunDef doubleBarrel = with(RIFLE, new Mechanics.Trigger.Instant(), 2);
        GunState s = loaded(doubleBarrel, GunDef.FireMode.SEMI, 30);
        Sch sch = new Sch();
        Rec rec = new Rec();
        ShotScheduler.Result r = sch.tick(true, false, 1, doubleBarrel, s, rec);
        assertEquals(2, r.shots().size());
        assertEquals(r.shots().get(0).subTick(), r.shots().get(1).subTick());
        assertEquals(28, GunLogic.roundsLeft(doubleBarrel, r.state()));
    }
}
