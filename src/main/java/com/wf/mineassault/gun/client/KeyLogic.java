package com.wf.mineassault.gun.client;

import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

/**
 * Which action each key press starts, and the timeouts that gate repeats. Client thread; times: seconds. Per tick:
 * {@link #begin}, then per key in poll order; a started action spends {@code free} (one per tick, except where noted).
 * Effects (animator, cues, packets) are the caller's; reload tap-vs-hold state survives equip.
 */
final class KeyLogic {
    /** Read lazily. */
    interface Facts extends ActionAdmission.Facts {
        boolean magChoosable(Underbarrel.Armed armed);

        boolean underMotions();
    }

    sealed interface ReloadDecision {
    }

    /** {@link ActionAdmission.StopLoad}, {@code UNJAM} clip, or a reload. */
    record Start(ActionAdmission.Plan plan) implements ReloadDecision {
    }

    /** Wheel not yet shown: caller {@link #spend}s when it opened. */
    record OpenWheel() implements ReloadDecision {
    }

    record Inspect(GunAction clip, boolean under) {
    }

    /** Mag-check press: {@code CLIP} = play it (readout at its commit), {@code READOUT} = at once. */
    enum MagCheck {
        CLIP, READOUT, NONE
    }

    /** {@code messageKey} null => no action-bar line. */
    record Light(int on, int laserOff, @Nullable String messageKey) {
    }

    private Facts facts;
    private GunDef def;
    private GunState s;
    private Underbarrel.Armed armed;
    @Nullable
    private GunAction act;
    private boolean free;
    private float now;

    private float reloadPressed = -1;
    @Nullable
    private GunDef.FireMode modeFrom;
    @Nullable
    private GunDef.FireMode modeTo;
    private float modeUntil;
    private float cycleUntil;
    @Nullable
    private GunAction cycleClip;
    @Nullable
    private GunActions.Kind cycleKind;
    private boolean manualCharge;
    private boolean underTo;
    private float underUntil;

    /** Call after {@link #tickUnder}: underbarrel switch pending => keys refused. */
    void begin(GunDef def, GunState s, @Nullable GunAction act, boolean blocked, float now, Facts facts) {
        begin(def, s, act, blocked, now, facts, false);
    }

    /** {@link #begin(GunDef, GunState, GunAction, boolean, float, Facts)} with the server {@code manualCharge}. */
    void begin(GunDef def, GunState s, @Nullable GunAction act, boolean blocked, float now, Facts facts,
               boolean manualCharge) {
        this.def = def;
        this.s = s;
        this.act = act;
        this.now = now;
        this.facts = facts;
        this.manualCharge = manualCharge;
        armed = Underbarrel.armed(def, s);
        free = !blocked && ActionGate.keysFree(act) && underUntil == 0;
    }

    Underbarrel.Armed armed() {
        return armed;
    }

    boolean free() {
        return free;
    }

    void spend() {
        free = false;
    }

    void clear() {
        modeFrom = modeTo = null;
        cycleUntil = 0;
        underUntil = 0;
    }

    /** Spends {@code free}; null => refused. */
    @Nullable
    private ActionAdmission.Plan start(GunActions.Kind kind, int magSlot) {
        ActionAdmission.Plan p = free ? ActionAdmission.plan(kind, armed, act, facts, magSlot) : null;
        if (p != null) {
            free = false;
        }
        return p;
    }

    @Nullable
    private Start reload(int magSlot) {
        ActionAdmission.Plan p = start(GunActions.Kind.RELOAD, magSlot);
        return p == null ? null : new Start(p);
    }

    /** Wheel pick (inventory slot, -1 none). */
    @Nullable
    Start wheelPick(int wheel) {
        return wheel >= 0 && armed.state().bolt() != Bolt.JAMMED ? reload(wheel) : null;
    }

    /** Shell wheel pick: a normal reload, the pick rides the command. */
    @Nullable
    Start roundPick() {
        return armed.state().bolt() != Bolt.JAMMED ? reload(-1) : null;
    }

    /** One RELOAD press; {@code blocked} => cannot end a running load. */
    @Nullable
    ReloadDecision reloadClick(boolean blocked) {
        if (!free) {
            ActionAdmission.Plan p = blocked ? null
                    : ActionAdmission.plan(GunActions.Kind.RELOAD, armed, act, facts, -1);
            return p instanceof ActionAdmission.StopLoad ? new Start(p) : null;
        }
        if (armed.state().bolt() != Bolt.JAMMED && facts.magChoosable(armed)) {
            reloadPressed = now;
            return null;
        }
        return reload(-1);
    }

    /** After the click loop: pending press resolves on release (tap) or {@link MagSelect#HOLD_S} (hold). */
    @Nullable
    ReloadDecision reloadHeld(boolean reloadDown) {
        if (reloadPressed < 0) {
            return null;
        }
        boolean tap = !reloadDown;
        if (!tap && now - reloadPressed < MagSelect.HOLD_S) {
            return null;
        }
        reloadPressed = -1;
        if (tap) {
            return reload(-1);
        }
        return free ? new OpenWheel() : null;
    }

    @Nullable
    ActionAdmission.Job service() {
        return (ActionAdmission.Job) start(GunActions.Kind.SERVICE, -1);
    }

    @Nullable
    ActionAdmission.Job clean() {
        return (ActionAdmission.Job) start(GunActions.Kind.CLEAN, -1);
    }

    boolean barrel() {
        return start(GunActions.Kind.BARREL, -1) != null;
    }

    /** Clip of the unload; null => nothing to unload. */
    @Nullable
    GunAction unload() {
        return start(GunActions.Kind.UNLOAD, -1) instanceof ActionAdmission.Clip c ? c.clip() : null;
    }

    boolean mode() {
        ActionAdmission.Plan p = start(GunActions.Kind.MODE, -1);
        if (p == null) {
            return false;
        }
        GunState ws = armed.state();
        modeFrom = ws.mode();
        modeTo = GunLogic.nextMode(armed.def(), ws).mode();
        modeUntil = now + (((ActionAdmission.Clip) p).ticks() + ShotPrediction.MAX_RTT_TICKS) / 20F;
        return true;
    }

    /** Mode the selector heads for: pending switch until the synced mode leaves its origin or the deadline. */
    GunDef.FireMode selectorMode(GunState s, float now) {
        if (modeTo != null && (s.mode() != modeFrom || now > modeUntil)) {
            modeFrom = modeTo = null;
        }
        return modeTo != null ? modeTo : s.mode();
    }

    /**
     * {@code clicked}: manual cycle key. Auto-cycle (server rule) when spent and idle, unless a sent cycle is not yet
     * in the bolt: 2nd cycle would eject a live round. Non-manual action: the key racks the bolt ({@code charge}) whatever
     * the chamber holds; {@code manualCharge} only stops the automatic charge after a reload.
     */
    boolean cycle(boolean clicked, boolean autoCycle) {
        return cycle(clicked, autoCycle, manualCharge);
    }

    boolean cycle(boolean clicked, boolean autoCycle, boolean manualCharge) {
        cycleClip = null;
        cycleKind = null;
        GunState ws = armed.state();
        if (armed.def().action() != GunDef.Action.MANUAL) {
            return charge(clicked);
        }
        if (cycleUntil != 0 && (ws.bolt() != Bolt.SPENT || now > cycleUntil)) {
            cycleUntil = 0;
        }
        boolean cycle = autoCycle && act == null && ws.bolt() == Bolt.SPENT && cycleUntil == 0 || clicked;
        if (!cycle || !(start(GunActions.Kind.CYCLE, -1) instanceof ActionAdmission.Clip c)) {
            return false;
        }
        cycleClip = c.clip();
        cycleKind = c.kind();
        cycleUntil = now + (c.ticks() + ShotPrediction.MAX_RTT_TICKS) / 20F;
        return true;
    }

    /** Charging-handle key: only on {@code clicked}; no auto rack. */
    boolean charge(boolean clicked) {
        if (!clicked || !(start(GunActions.Kind.CHARGE, -1) instanceof ActionAdmission.Clip c)) {
            return false;
        }
        cycleClip = c.clip();
        cycleKind = c.kind();
        return true;
    }

    @Nullable
    GunAction cycleClip() {
        return cycleClip;
    }

    @Nullable
    GunActions.Kind cycleKind() {
        return cycleKind;
    }

    /** Underbarrel switch to {@link #underTo}; trigger held off ({@link #underPending}) until synced or deadline. */
    boolean underSwitch() {
        if (free && underUntil == 0 && Underbarrel.path(s.attachments()) != null) {
            underTo = !s.under();
            underUntil = now + ShotPrediction.MAX_RTT_TICKS / 20F;
            free = false;
            return true;
        }
        return false;
    }

    boolean underTo() {
        return underTo;
    }

    boolean underPending() {
        return underUntil != 0;
    }

    void tickUnder(GunState s, float now) {
        if (underUntil != 0 && (s.under() == underTo || now > underUntil)) {
            underUntil = 0;
        }
    }

    /** Combined laser + light unit: laser -> flashlight -> both. */
    static Light light(GunDef def, GunState s) {
        if (WeaponLight.combined(def, s)) {
            WeaponLight.Mode next = WeaponLight.Mode.of(s).next();
            GunState to = next.apply(s);
            return new Light(to.light() ? 1 : 0, to.laserOff() ? 1 : 0, next.key());
        }
        return new Light(s.light() ? 0 : 1, 0, null);
    }

    boolean attachments() {
        return free && act == null;
    }

    /** {@code CLIP} spends {@code free}; {@code NONE}: a check already runs. */
    MagCheck magCheck() {
        if (act == GunAction.MAG_CHECK) {
            return MagCheck.NONE;
        }
        if (!free || act != null || armed.under() || !(def.feed() instanceof GunDef.Feed.Magazine) || s.mag().isEmpty()
                || !def.animations().containsKey(GunAction.MAG_CHECK)) {
            return MagCheck.READOUT;
        }
        free = false;
        return MagCheck.CLIP;
    }

    @Nullable
    Inspect inspect() {
        if (!free || act != null) {
            return null;
        }
        free = false;
        if (facts.underMotions()) {
            return new Inspect(GunLogic.roundsLeft(armed.def(), armed.state()) > 0 ? GunAction.INSPECT
                    : GunAction.INSPECT_EMPTY, true);
        }
        boolean loaded = GunLogic.tactical(def, s);
        return new Inspect(def.feed() instanceof GunDef.Feed.Magazine && s.mag().isEmpty()
                ? loaded ? GunAction.INSPECT_UNLOADED : GunAction.INSPECT_UNLOADED_EMPTY
                : loaded ? GunAction.INSPECT : GunAction.INSPECT_EMPTY, false);
    }
}
