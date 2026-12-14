package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.view.ChamberView.Content;
import com.wf.mineassault.view.ChamberView.Shown;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

/** The chambered round's situation table: what shows at the seat as the action opens and shuts. */
class ChamberViewTest {
    static final ResourceLocation A = Ids.parse("wflib:5.56x45/ball");
    static final ResourceLocation B = Ids.parse("wflib:5.56x45/tracer");
    static final float OAL = 0.057F, EJECT = 0.07F;
    /** Out to 90 mm and home. */
    static final float[] STROKE = {0, 0.02F, 0.05F, 0.075F, 0.09F, 0.06F, 0.03F, 0};

    /** State content held while a stroke plays. */
    static final class Gun {
        final ChamberView view = new ChamberView();
        Content chamber = Content.NONE;
        ResourceLocation chambered, next, fired = A;
        boolean held;
        float time;

        Gun state(Content c, ResourceLocation round, ResourceLocation next) {
            chamber = c;
            chambered = round;
            this.next = next;
            return this;
        }

        Shown frame(GunAction a, float open) {
            time += 0.01F;
            return view.step(new ChamberView.In(a, time, chamber, chambered, next, fired, B, open, held, OAL, EJECT));
        }

        /** A new action. */
        List<Shown> play(GunAction a, float... open) {
            time = 0;
            view.step(new ChamberView.In(a, 0, chamber, chambered, next, fired, B, open[0], held, OAL, EJECT));
            List<Shown> out = new ArrayList<>();
            for (int i = 1; i < open.length; i++) out.add(frame(a, open[i]));
            return out;
        }

        Gun rest() {
            frame(null, 0);
            return this;
        }
    }

    static long ejects(List<Shown> s) {
        return s.stream().filter(Shown::eject).count();
    }

    static List<Content> contents(List<Shown> s) {
        return s.stream().map(Shown::content).toList();
    }

    @Test
    void shutActionShowsNothing() {
        Gun g = new Gun().state(Content.LIVE, A, B);
        assertEquals(Content.NONE, g.frame(null, 0).content());
        assertEquals(Content.NONE, g.frame(null, 0.002F).content(), "under 3 mm");
        Shown s = g.frame(null, 0.01F);
        assertEquals(Content.LIVE, s.content());
        assertEquals(0.01F, s.back(), 1e-6F);
    }

    @Test
    void closedFireShowsNothingBackThenFeedsTheNext() {
        Gun g = new Gun().state(Content.LIVE, B, null).rest();
        List<Shown> s = g.play(GunAction.FIRE, STROKE);
        assertEquals(List.of(Content.NONE, Content.NONE, Content.NONE, Content.NONE), contents(s).subList(0, 4),
                "the ejected particle is the case");
        Shown far = s.get(4), near = s.get(5);
        assertEquals(Content.LIVE, far.content());
        assertEquals(OAL, far.back(), 1e-6F, "waits at the lips' end of the stroke");
        assertEquals(1, far.lift(), 1e-6F);
        assertEquals(0.03F, near.back(), 1e-6F, "pushed by the bolt face");
        assertEquals(0, near.lift(), 1e-6F, "on the bore line");
        assertEquals(0, ejects(s), "no ride ejection on fire");
        assertTrue(contents(g.play(GunAction.FIRE_LAST, STROKE)).stream().allMatch(c -> c == Content.NONE));
    }

    @Test
    void aSecondShotRestartsTheStroke() {
        Gun g = new Gun().state(Content.LIVE, B, null).rest();
        g.play(GunAction.FIRE, 0, 0.09F, 0.03F);
        assertEquals(Content.NONE, g.play(GunAction.FIRE, 0, 0.02F).getFirst().content(), "back stroke again");
    }

    @Test
    void manualSpentCaseShowsOnlyAsTheBoltOpens() {
        Gun g = new Gun().state(Content.SPENT, null, B);
        assertEquals(Content.NONE, g.frame(null, 0).content());
        Shown s = g.frame(null, 0.02F);
        assertEquals(Content.SPENT, s.content());
        assertEquals(A, s.round(), "the fired variant");
    }

    @Test
    void cycleRidesTheCaseOutOnceThenChambersTheNext() {
        Gun g = new Gun().state(Content.SPENT, null, B).rest();
        List<Shown> s = g.play(GunAction.CYCLE, STROKE);
        assertEquals(List.of(Content.SPENT, Content.SPENT, Content.NONE, Content.NONE, Content.LIVE, Content.LIVE,
                Content.NONE), contents(s));
        assertEquals(1, ejects(s));
        assertTrue(s.get(2).eject(), "at the ejection point (70 mm)");
        assertEquals(B, s.get(4).round());
    }

    @Test
    void cycleWithAShortStrokeLetsGoAtTheTurn() {
        Gun g = new Gun().state(Content.SPENT, null, null).rest();
        List<Shown> s = g.play(GunAction.CYCLE, 0, 0.02F, 0.04F, 0.02F, 0);
        assertEquals(1, ejects(s));
        assertTrue(s.get(2).eject());
        assertEquals(List.of(Content.SPENT, Content.SPENT, Content.NONE, Content.NONE), contents(s), "feed empty");
    }

    @Test
    void cycleOfAChamberedRoundThrowsItLive() {
        Gun g = new Gun().state(Content.LIVE, A, B).rest();
        List<Shown> s = g.play(GunAction.CYCLE, STROKE);
        assertEquals(Content.LIVE, s.getFirst().content());
        assertEquals(A, s.getFirst().round());
        assertEquals(1, ejects(s));
        assertEquals(B, s.get(4).round(), "next, though the state has not committed");
    }

    @Test
    void aCaseAlreadyGoneIsNotDrawnOrThrownAgain() {
        Gun g = new Gun().state(Content.SPENT, null, B).rest();
        g.play(GunAction.CYCLE, 0, 0.02F);
        g.chamber = Content.NONE;  // fallback ejection took it
        List<Shown> s = List.of(g.frame(GunAction.CYCLE, 0.05F), g.frame(GunAction.CYCLE, 0.09F));
        assertEquals(List.of(Content.NONE, Content.NONE), contents(s));
        assertEquals(0, ejects(s));
    }

    @Test
    void chargeAfterAnEmptyReloadKeepsTheChamberEmptyUntilTheBoltRuns() {
        Gun g = new Gun().rest();
        g.play(GunAction.RELOAD_EMPTY, 0, 0);
        g.state(Content.LIVE, B, null);  // swap committed: state chambered
        List<Shown> s = g.play(GunAction.CHARGE, STROKE);
        assertEquals(List.of(Content.NONE, Content.NONE, Content.NONE, Content.NONE, Content.LIVE, Content.LIVE,
                Content.NONE), contents(s));
        assertEquals(0, ejects(s));
    }

    @Test
    void boltReleaseOfAnEmptyReloadFeedsOnlyAfterTheCommit() {
        Gun g = new Gun().rest();
        List<Shown> held = g.play(GunAction.RELOAD_EMPTY, 0.09F, 0.09F, 0.09F);
        assertEquals(List.of(Content.NONE, Content.NONE), contents(held), "locked open, empty");
        g.state(Content.LIVE, B, null);
        assertEquals(Content.NONE, g.frame(GunAction.RELOAD_EMPTY, 0.09F).content(), "not moving yet");
        Shown s = g.frame(GunAction.RELOAD_EMPTY, 0.04F);
        assertEquals(Content.LIVE, s.content());
        assertEquals(B, s.round());
    }

    @Test
    void tacticalReloadKeepsTheSeatedRound() {
        Gun g = new Gun().state(Content.LIVE, A, B).rest();
        for (GunAction a : new GunAction[]{GunAction.RELOAD_TACTICAL, GunAction.UNLOAD, GunAction.LOAD_LOOP}) {
            Shown s = g.play(a, 0, 0.05F).getFirst();
            assertEquals(Content.LIVE, s.content(), a.name());
            assertEquals(0, s.back(), 1e-6F, "does not ride");
            assertFalse(s.eject());
        }
    }

    @Test
    void inspectPressChecksWithoutEjecting() {
        Gun g = new Gun().state(Content.LIVE, A, B).rest();
        List<Shown> s = g.play(GunAction.INSPECT, STROKE);
        assertEquals(0, ejects(s));
        assertEquals(ChamberView.PRESS_CHECK * EJECT, s.get(3).back(), 1e-6F, "clamped below the port");
        assertEquals(Content.LIVE, s.get(5).content(), "returns");
        assertEquals(A, s.get(5).round());
        assertTrue(contents(g.play(GunAction.INSPECT_EMPTY, STROKE)).stream().allMatch(c -> c == Content.NONE));
    }

    @Test
    void heldRoundOwnsTheShell() {
        Gun g = new Gun().state(Content.LIVE, A, B).rest();
        g.play(GunAction.INSPECT, 0, 0.05F);
        g.held = true;
        assertEquals(Content.NONE, g.frame(GunAction.INSPECT, 0.05F).content());
    }

    @Test
    void loadStartEmptyTakesOverWhenTheHeldRoundHides() {
        Gun g = new Gun().rest();
        assertEquals(Content.NONE, g.play(GunAction.LOAD_START_EMPTY, 0.07F, 0.07F).getFirst().content());
        g.held = true;
        g.frame(GunAction.LOAD_START_EMPTY, 0.07F);
        g.held = false;
        Shown s = g.frame(GunAction.LOAD_START_EMPTY, 0.01F);
        assertEquals(Content.LIVE, s.content());
        assertEquals(B, s.round(), "the incoming round");
    }

    @Test
    void loadStartEmptyHeldRoundHiddenOpenIsNotChambered() {
        Gun g = new Gun().rest();
        g.held = true;
        g.frame(GunAction.LOAD_START_EMPTY, 0.077F);
        g.held = false;
        assertEquals(Content.NONE, g.frame(GunAction.LOAD_START_EMPTY, 0.077F).content(), "clip key 0 flash");
        assertEquals(Content.NONE, g.frame(GunAction.LOAD_START_EMPTY, 0.01F).content(), "bolt closing empty");
    }
}
