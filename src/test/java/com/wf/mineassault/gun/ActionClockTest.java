package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static com.wf.mineassault.gun.GunLogicTest.gun;
import static com.wf.mineassault.gun.GunLogicTest.withMag;
import static org.junit.jupiter.api.Assertions.*;

class ActionClockTest {
    static Map<GunAction, List<GunDef.Segment>> clips(Object... actionSeconds) {
        Map<GunAction, List<GunDef.Segment>> a = new EnumMap<>(GunAction.class);
        for (int i = 0; i < actionSeconds.length; i += 2) {
            a.put((GunAction) actionSeconds[i], List.of(new GunDef.Segment("c", 0, (Float) actionSeconds[i + 1], 1)));
        }
        return a;
    }

    /** Ticks elapsed until {@code due} holds after a countdown, from the clock's current state. */
    static int ticksUntil(ActionClock c, java.util.function.BooleanSupplier due) {
        for (int t = 1; t < 10_000; t++) {
            c.countdown();
            if (due.getAsBoolean()) {
                return t;
            }
        }
        throw new AssertionError("never due");
    }

    @Test
    void mainTimerExpiresAfterItsTicks() {
        ActionClock c = ActionClock.main(3);
        assertFalse(c.expired());
        assertFalse(c.countdown());
        assertFalse(c.countdown());
        assertTrue(c.countdown());
        assertTrue(c.expired());
        assertTrue(ActionClock.main(0).expired(), "zero-tick action completes at start");
    }

    @Test
    void swapBroadcastsEachStepAtItsBoundaryAndCommitsAtTheEnd() {
        GunDef d = gun("matestg:rifle").withAnimations(clips(GunAction.RELOAD_TACTICAL, 2F, GunAction.CHARGE, 0.5F),
                Map.of(), Map.of());
        GunState dry = withMag(d, mag(1, BALL, 5));
        ActionClock c = ActionClock.swap(d, dry, 30, true, true);
        assertEquals(50, c.left());
        assertEquals(GunAction.RELOAD_TACTICAL, c.headline());
        assertTrue(c.main());
        assertFalse(c.quickFlip());
        assertNull(c.nextStepDue(), "first step is the headline");
        assertEquals(40, ticksUntil(c, () -> c.nextStepDue() == GunAction.CHARGE));
        assertNull(c.nextStepDue(), "each step once");
        assertFalse(c.claimDueCommit(), "no authored commit => only at the end");
        for (int i = 0; i < 9; i++) {
            assertFalse(c.countdown());
            assertFalse(c.claimDueCommit());
        }
        assertTrue(c.countdown());
        assertTrue(c.claimCommit());
        assertFalse(c.claimCommit(), "once");
    }

    @Test
    void authoredCommitFiresOnceMidRun() {
        GunDef d = gun("matestg:rifle").withAnimations(clips(GunAction.RELOAD_TACTICAL, 2F, GunAction.CHARGE, 0.5F),
                Map.of(GunAction.RELOAD_TACTICAL, 1.5F), Map.of());
        ActionClock c = ActionClock.swap(d, withMag(d, mag(1, BALL, 5)), 30, true, true);
        assertEquals(30, ticksUntil(c, c::claimDueCommit));
        assertFalse(c.claimDueCommit());
        assertFalse(c.claimCommit(), "end does not recommit");
    }

    @Test
    void barrelChangeCommitsAtItsAuthoredPointElseAtTheEnd() {
        GunDef d = gun("matestg:rifle");
        ActionClock c = ActionClock.barrel(d.withAnimations(clips(GunAction.BARREL_CHANGE, 5F),
                Map.of(GunAction.BARREL_CHANGE, 2F), Map.of()), 100);
        assertEquals(40, ticksUntil(c, c::claimDueCommit));
        assertFalse(c.claimCommit(), "end does not exchange again");
        ActionClock bare = ActionClock.barrel(d, 100);
        for (int i = 0; i < 99; i++) {
            bare.countdown();
            assertFalse(bare.claimDueCommit());
        }
        assertTrue(bare.countdown());
        assertTrue(bare.claimCommit());
    }

    @Test
    void commitAtTheStartIsTakenAtTheEndNotMidRun() {
        GunDef d = gun("matestg:rifle").withAnimations(clips(GunAction.RELOAD_TACTICAL, 2F, GunAction.CHARGE, 0.5F),
                Map.of(GunAction.RELOAD_TACTICAL, 5F), Map.of());
        ActionClock c = ActionClock.swap(d, withMag(d, mag(1, BALL, 5)), 30, true, true);
        for (int i = 0; i < 49; i++) {
            c.countdown();
            assertFalse(c.claimDueCommit(), "commitLeft 0 never reached before the timer ends");
        }
        assertTrue(c.countdown());
        assertTrue(c.claimCommit());
    }

    @Test
    void splitBoxInHalfOwnsTheCommit() {
        GunDef d = gun("matestg:rifle").withAnimations(
                clips(GunAction.RELOAD_TACTICAL, 1F, GunAction.MAG_IN_TACTICAL, 1F),
                Map.of(GunAction.MAG_IN_TACTICAL, 0.5F), Map.of());
        GunState chambered = GunLogic.chamberIfEmpty(d, withMag(d, mag(1, BALL, 5)));
        ActionClock c = ActionClock.swap(d, chambered, 30, true, true);
        assertEquals(40, c.left());
        assertEquals(30, ticksUntil(c, c::claimDueCommit), "10 ticks before the end");
        assertEquals(GunAction.MAG_IN_TACTICAL, nextAfter(ActionClock.swap(d, chambered, 30, true, true)));
    }

    private static GunAction nextAfter(ActionClock c) {
        GunAction step;
        while ((step = stepAfterTick(c)) == null) {
            assertFalse(c.expired());
        }
        return step;
    }

    private static GunAction stepAfterTick(ActionClock c) {
        c.countdown();
        return c.nextStepDue();
    }

    @Test
    void beltFeedCommitsWhenTheFeedStarts() {
        GunDef d = gun("matestg:rifle").withAnimations(
                clips(GunAction.RELOAD_TACTICAL, 2F, GunAction.LOAD_START, 1F, GunAction.BELT_FEED, 1.5F), Map.of(), Map.of());
        GunState unloaded = GunLogic.unloadMag(withMag(d, mag(1, BALL, 5))).after();
        ActionClock c = ActionClock.swap(d, unloaded, 50, false, true);
        assertEquals(List.of(GunAction.LOAD_START, GunAction.BELT_FEED),
                GunActions.magazineSteps(d, unloaded, 50, false, true));
        assertEquals(20, ticksUntil(c, c::claimDueCommit), "belt feed starts after the 20-tick magIn");
        assertEquals(GunAction.BELT_FEED, c.nextStepDue());
    }

    @Test
    void quickFlipIsAMainRunWithItsOwnCommit() {
        GunDef d = gun("matestg:rifle").withAnimations(clips(GunAction.RELOAD_QUICK, 1F),
                Map.of(GunAction.RELOAD_QUICK, 0.25F), Map.of());
        ActionClock c = ActionClock.quick(d);
        assertEquals(20, c.left());
        assertTrue(c.quickFlip());
        assertTrue(c.main());
        assertEquals(GunAction.RELOAD_QUICK, c.headline());
        assertNull(c.nextStepDue());
        assertEquals(5, ticksUntil(c, c::claimDueCommit));
    }

    @Test
    void perRoundLoadLoopsUntilNothingIsLeft() {
        GunDef d = gun("matestg:shotgun").withAnimations(clips(GunAction.LOAD_START, 0.2F, GunAction.LOAD_LOOP, 0.25F),
                Map.of(), Map.of());
        ActionClock c = ActionClock.load(d, false);
        assertTrue(c.perRound());
        assertFalse(c.main());
        assertEquals(ActionClock.Phase.LOAD_START, c.phase());
        assertEquals(GunAction.LOAD_START, c.headline());
        assertEquals(4, c.left());
        assertEquals(GunAction.LOAD_LOOP, c.afterStart(d, true));
        assertEquals(ActionClock.Phase.LOAD_LOOP, c.phase());
        assertEquals(5, c.left());
        assertEquals(GunAction.LOAD_LOOP, c.afterLoop(d, true));
        assertEquals(ActionClock.Phase.LOAD_LOOP, c.phase());
        assertEquals(GunAction.LOAD_END, c.afterLoop(d, false));
        assertEquals(ActionClock.Phase.LOAD_END, c.phase());
        assertEquals(0, c.left(), "loadStart authored, loadEnd absent => 0 s");
        assertFalse(c.requestStop(), "too late to stop");
    }

    /** Empty chamber: loadStartEmpty times the start; its round chambered, the loop only while one is left. */
    @Test
    void chamberStartLoopsOnlyWithRoundsLeft() {
        GunDef d = gun("matestg:shotgun").withAnimations(clips(GunAction.LOAD_START, 0.2F, GunAction.LOAD_START_EMPTY,
                1.5F, GunAction.LOAD_LOOP, 0.25F), Map.of(), Map.of());
        ActionClock c = ActionClock.load(d, true);
        assertEquals(GunAction.LOAD_START_EMPTY, c.headline());
        assertEquals(GunAction.LOAD_START_EMPTY, c.loadPhase());
        assertEquals(30, c.left());
        assertEquals(GunAction.LOAD_END, c.afterStart(d, false), "only the chambered round");
        ActionClock more = ActionClock.load(d, true);
        assertEquals(GunAction.LOAD_LOOP, more.afterStart(d, true));
    }

    @Test
    void stopRequestEndsAfterTheRoundInHand() {
        GunDef d = gun("matestg:shotgun").withAnimations(clips(GunAction.LOAD_START, 0.2F, GunAction.LOAD_LOOP, 0.25F),
                Map.of(), Map.of());
        ActionClock early = ActionClock.load(d, false);
        assertTrue(early.requestStop());
        assertEquals(GunAction.LOAD_END, early.afterStart(d, true), "stop in loadStart => no round");
        assertEquals(ActionClock.Phase.LOAD_END, early.phase());

        ActionClock mid = ActionClock.load(d, false);
        mid.afterStart(d, true);
        assertTrue(mid.requestStop());
        assertEquals(GunAction.LOAD_END, mid.afterLoop(d, true), "stopped: more rounds ignored");
    }

    @Test
    void bulkLoadGoesStraightToEndAndCannotBeStopped() {
        GunDef d = gun("matestg:shotgun").withAnimations(clips(GunAction.LOAD_START, 0.2F), Map.of(), Map.of());
        ActionClock c = ActionClock.load(d, false);
        assertFalse(c.perRound());
        assertFalse(c.requestStop());
        assertEquals(GunAction.LOAD_END, c.afterStart(d, true));
        assertEquals(ActionClock.Phase.LOAD_END, c.phase());
    }

    @Test
    void unauthoredLoadFallsBackToPerRoundWithFallbackTimes() {
        GunDef d = gun("matestg:shotgun").withAnimations(clips(), Map.of(), Map.of());
        ActionClock c = ActionClock.load(d, false);
        assertTrue(c.perRound());
        assertEquals(ActionTimes.ticks(d, GunAction.LOAD_START), c.left());
        c.afterStart(d, true);
        assertEquals(ActionTimes.ticks(d, GunAction.LOAD_LOOP), c.left());
    }
}
