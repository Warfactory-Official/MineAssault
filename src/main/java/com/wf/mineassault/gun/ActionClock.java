package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Timer / phase state of one {@link GunActions} run, no Minecraft types. Shell applies the effects; this decides
 * when: countdown, commit point, per-step broadcasts, internal-feed load phases.
 */
final class ActionClock {
    enum Phase {MAIN, LOAD_START, LOAD_LOOP, LOAD_END}

    private Phase phase;
    private int left;
    private final boolean quick;
    private final boolean perRound;
    /** {@link GunAction#LOAD_START_EMPTY} start: its round goes to the chamber. */
    private boolean chamber;
    private boolean stop;
    private List<GunAction> steps = List.of();
    private int[] stepLeft = {};
    private int nextStep;
    /** Commit when {@link #left} reaches it; {@code < 0} => at the end. */
    private int commitLeft = -1;
    private boolean committed;

    private ActionClock(Phase phase, int left, boolean quick, boolean perRound) {
        this.phase = phase;
        this.left = left;
        this.quick = quick;
        this.perRound = perRound;
    }

    static ActionClock main(int ticks) {
        return new ActionClock(Phase.MAIN, ticks, false, false);
    }

    static ActionClock barrel(GunDef def, int ticks) {
        ActionClock c = main(ticks);
        c.commitLeft = commitLeft(def, ticks, GunAction.BARREL_CHANGE);
        return c;
    }

    /** UNLOAD; cylinder: commit (spent cases gone) at the eject stroke. */
    static ActionClock unload(GunDef def, int ticks) {
        ActionClock c = main(ticks);
        c.commitLeft = ejectLeft(def, ticks);
        return c;
    }

    /**
     * Soonest eject commit, ticks: others play the action {@code lagCompInterpTicks} late and throw the cases the
     * synced stack still holds then.
     */
    static final int MIN_EJECT_TICKS = 8;

    /** Ticks left of {@code ticks} at a cylinder's {@code ejectDelay}; no cylinder => -1. */
    private static int ejectLeft(GunDef def, int ticks) {
        return GunLogic.cylinder(def)
                ? Math.max(0, ticks - Math.max(MIN_EJECT_TICKS, Math.round(def.effects().ejectDelay() * 20))) : -1;
    }

    /** Coupled-magazine flip. */
    static ActionClock quick(GunDef def) {
        ActionClock c = new ActionClock(Phase.MAIN, ActionTimes.ticks(def, GunActions.QUICK), true, false);
        c.commitLeft = commitLeft(def, c.left, GunActions.QUICK);
        return c;
    }

    /** Magazine swap: {@link GunActions#magazineSteps} timeline + commit point. */
    static ActionClock swap(GunDef def, GunState s, int incoming, boolean seatedBoxed, boolean incomingBoxed) {
        return swap(def, s, incoming, seatedBoxed, incomingBoxed, false);
    }

    static ActionClock swap(GunDef def, GunState s, int incoming, boolean seatedBoxed, boolean incomingBoxed,
                            boolean manualCharge) {
        List<GunAction> steps = GunActions.magazineSteps(def, s, incoming, seatedBoxed, incomingBoxed, manualCharge);
        int[] ends = new int[steps.size()];
        int ticks = 0;
        for (int i = 0; i < ends.length; i++) {
            ends[i] = ticks += GunActions.stepTicks(def, steps.get(i));
        }
        ActionClock c = new ActionClock(Phase.MAIN, ticks, false, false);
        c.steps = steps;
        c.stepLeft = new int[steps.size()];
        for (int i = 1; i < ends.length; i++) {
            c.stepLeft[i] = ticks - ends[i - 1];
        }
        c.nextStep = 1;
        c.commitLeft = commitLeft(def, ticks, steps.getFirst() == GunAction.RELOAD_EMPTY
                ? new GunAction[]{GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL} : new GunAction[]{steps.getFirst()});
        if (c.commitLeft < 0 && steps.size() > 1) {
            // RELOAD_TACTICAL/RELOAD_EMPTY split off its box-in half (magInTactical/magInEmpty): the commit lives there.
            GunAction second = steps.get(1);
            if ((second == GunAction.MAG_IN_TACTICAL || second == GunAction.MAG_IN_EMPTY)
                    && ActionTimes.has(def, second)) {
                Float t = def.commits().get(second);
                if (t != null) {
                    c.commitLeft = Math.max(0, ticks - ends[0] - Math.round(t * 20));
                }
            }
        }
        int beltFeed = Math.max(steps.indexOf(GunAction.BELT_FEED), steps.indexOf(GunAction.BELT_FEED_OPEN));
        if (beltFeed >= 0 && c.commitLeft < 0) {
            c.commitLeft = c.stepLeft[beltFeed];
        }
        return c;
    }

    /** Cell swap: one {@code reloadTactical} (cell seated) / {@code reloadEmpty} step + its commit point. */
    static ActionClock cell(GunDef def, GunState s) {
        GunAction step = GunLogic.tactical(def, s) ? GunAction.RELOAD_TACTICAL : GunAction.RELOAD_EMPTY;
        ActionClock c = new ActionClock(Phase.MAIN, GunActions.stepTicks(def, step), false, false);
        c.steps = List.of(step);
        c.stepLeft = new int[1];
        c.nextStep = 1;
        c.commitLeft = commitLeft(def, c.left, step == GunAction.RELOAD_EMPTY
                ? new GunAction[]{GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL} : new GunAction[]{step});
        return c;
    }

    /** Internal-feed load, starting in {@link Phase#LOAD_START}; {@code chamber} => {@link GunAction#LOAD_START_EMPTY}. */
    static ActionClock load(GunDef def, boolean chamber) {
        ActionClock c = new ActionClock(Phase.LOAD_START,
                loadTicks(def, chamber ? GunAction.LOAD_START_EMPTY : GunAction.LOAD_START), false,
                ActionAdmission.perRound(def));
        c.chamber = chamber;
        c.commitLeft = ejectLeft(def, c.left);
        return c;
    }

    boolean chamber() {
        return chamber;
    }

    /** Ticks left at the commit of the first animated of {@code chain}; none authored => -1. */
    private static int commitLeft(GunDef def, int ticks, GunAction... chain) {
        for (GunAction a : chain) {
            if (ActionTimes.has(def, a)) {
                Float t = def.commits().get(a);
                return t == null ? -1 : Math.max(0, ticks - Math.round(t * 20));
            }
        }
        return -1;
    }

    /** Authored loadStart => other load phases absent = 0 s; nothing authored => fallback. */
    private static int loadTicks(GunDef def, GunAction a) {
        return ActionTimes.has(def, a) || !ActionTimes.has(def, GunAction.LOAD_START) ? ActionTimes.ticks(def, a) : 0;
    }

    Phase phase() {
        return phase;
    }

    /** {@link ActionAdmission#plan} {@code running}. */
    @Nullable
    GunAction loadPhase() {
        return switch (phase) {
            case MAIN -> null;
            case LOAD_START -> chamber ? GunAction.LOAD_START_EMPTY : GunAction.LOAD_START;
            case LOAD_LOOP -> GunAction.LOAD_LOOP;
            case LOAD_END -> GunAction.LOAD_END;
        };
    }

    int left() {
        return left;
    }

    boolean quickFlip() {
        return quick;
    }

    boolean perRound() {
        return perRound;
    }

    /** MAIN timeline (flip / swap / non-reload action) rather than a load phase. */
    boolean main() {
        return quick || phase == Phase.MAIN;
    }

    /** First step the client animates. */
    GunAction headline() {
        return phase != Phase.MAIN ? (chamber ? GunAction.LOAD_START_EMPTY : GunAction.LOAD_START)
                : quick ? GunAction.RELOAD_QUICK
                : steps.getFirst();
    }

    /** One tick; true => timer ran out. */
    boolean countdown() {
        return --left <= 0;
    }

    boolean expired() {
        return left <= 0;
    }

    /** Commit point reached mid-run, once. */
    boolean claimDueCommit() {
        return !committed && left <= commitLeft && claimCommit();
    }

    /** True once, unless already committed. */
    boolean claimCommit() {
        if (committed) {
            return false;
        }
        committed = true;
        return true;
    }

    /** Next step whose start is due, else null; one per call. */
    @Nullable
    GunAction nextStepDue() {
        return nextStep < steps.size() && left <= stepLeft[nextStep] ? steps.get(nextStep++) : null;
    }

    /** Per-round load, loadStart / loadLoop: end after the round in hand. True => accepted. */
    boolean requestStop() {
        if (perRound && (phase == Phase.LOAD_START || phase == Phase.LOAD_LOOP)) {
            stop = true;
            return true;
        }
        return false;
    }

    /**
     * LOAD_START timer out; returns the phase action to broadcast. Bulk load: effects before this. {@code more}: room and
     * a round left (always after a plain start: its round loads in the loop).
     */
    GunAction afterStart(GunDef def, boolean more) {
        if (perRound && !stop && more) {
            phase = Phase.LOAD_LOOP;
            left = loadTicks(def, GunAction.LOAD_LOOP);
            return GunAction.LOAD_LOOP;
        }
        return toEnd(def);
    }

    /** LOAD_LOOP timer out, round applied; {@code more}: room and a round left. */
    GunAction afterLoop(GunDef def, boolean more) {
        if (!stop && more) {
            left = loadTicks(def, GunAction.LOAD_LOOP);
            return GunAction.LOAD_LOOP;
        }
        return toEnd(def);
    }

    private GunAction toEnd(GunDef def) {
        phase = Phase.LOAD_END;
        left = loadTicks(def, GunAction.LOAD_END);
        return GunAction.LOAD_END;
    }
}
