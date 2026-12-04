package com.wf.mineassault.gun.client;

import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Cleaning;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Service;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

/**
 * Which action each key press starts, and the timeouts that gate repeats. Client thread; times: seconds. Per tick:
 * {@link #begin}, then per key in poll order; a started action spends {@code free} (one per tick, except where noted).
 * Effects (animator, cues, packets) are the caller's; reload tap-vs-hold state survives equip.
 */
final class KeyLogic {
    /** Inventory facts, queried lazily. */
    interface Facts {
        boolean offhandEmpty();

        boolean magChoosable(Underbarrel.Armed armed);

        int acceptedRounds(GunDef def);

        int magazineSlot(GunDef def, GunState s, int magSlot);

        @Nullable
        Service.Pick servicePick(GunDef def, GunState s);

        boolean cleaningKit();

        boolean spareBarrel(GunDef def);

        boolean underMotions();
    }

    enum ReloadKind {QUICK, INTERNAL, MAGAZINE}

    /** {@code loops}: INTERNAL load-loop count; {@code slot}: MAGAZINE inventory slot. */
    record ReloadPlan(ReloadKind kind, int loops, int slot) {
    }

    sealed interface ReloadDecision {
    }

    record Reload(ReloadPlan plan, int magSlot) implements ReloadDecision {
    }

    record StopLoad() implements ReloadDecision {
    }

    record Unjam() implements ReloadDecision {
    }

    /** Wheel not yet shown: caller {@link #spend}s when it opened. */
    record OpenWheel() implements ReloadDecision {
    }

    record Hold(GunActions.Kind command, int ticks) {
    }

    record Inspect(GunAction clip, boolean under) {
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
    private boolean underTo;
    private float underUntil;

    void begin(GunDef def, GunState s, @Nullable GunAction act, boolean blocked, float now, Facts facts) {
        this.def = def;
        this.s = s;
        this.act = act;
        this.now = now;
        this.facts = facts;
        armed = Underbarrel.armed(def, s);
        free = !blocked && ActionGate.keysFree(act);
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

    /** Predicts the server's choice in {@code GunActions.start} for the armed weapon; null => server would refuse. */
    @Nullable
    static ReloadPlan plan(Underbarrel.Armed armed, Facts f, int magSlot) {
        GunDef d = armed.def();
        GunState st = armed.state();
        if (d.disposable() != null) {
            return null;
        }
        if (d.feed() instanceof GunDef.Feed.Internal in) {
            int room = GunLogic.internalFree(d, st);
            int have = f.acceptedRounds(d);
            if (room == 0 || have == 0) {
                return null;
            }
            boolean perRound = in.perRound() && (d.animations().containsKey(GunAction.LOAD_LOOP)
                    || !d.animations().containsKey(GunAction.LOAD_START));
            return new ReloadPlan(ReloadKind.INTERNAL, perRound ? Math.min(room, have) : 0, -1);
        }
        if (GunLogic.quick(d, st)) {
            return new ReloadPlan(ReloadKind.QUICK, 0, -1);
        }
        int slot = f.magazineSlot(d, st, magSlot);
        return slot < 0 ? null : new ReloadPlan(ReloadKind.MAGAZINE, 0, slot);
    }

    @Nullable
    private Reload tryReload(int magSlot) {
        ReloadPlan p = plan(armed, facts, magSlot);
        if (p == null) {
            return null;
        }
        free = false;
        return new Reload(p, magSlot);
    }

    /** Wheel pick (inventory slot, -1 none). */
    @Nullable
    Reload wheelPick(int wheel) {
        return wheel >= 0 && free && armed.state().bolt() != Bolt.JAMMED ? tryReload(wheel) : null;
    }

    /** One RELOAD press; {@code blocked} => cannot end a running load. */
    @Nullable
    ReloadDecision reloadClick(boolean blocked) {
        if (!blocked && (act == GunAction.LOAD_START || act == GunAction.LOAD_LOOP)) {
            return new StopLoad();
        }
        if (free && armed.state().bolt() == Bolt.JAMMED) {
            free = false;
            return new Unjam();
        }
        if (free && facts.magChoosable(armed)) {
            reloadPressed = now;
            return null;
        }
        return free ? tryReload(-1) : null;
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
        if (free && tap) {
            return tryReload(-1);
        }
        return free ? new OpenWheel() : null;
    }

    @Nullable
    Hold service() {
        Service.Pick pick = free && !armed.under() && facts.offhandEmpty() ? facts.servicePick(def, s) : null;
        if (pick == null) {
            return null;
        }
        free = false;
        return new Hold(GunActions.Kind.SERVICE, Service.ticks(def, pick.role()));
    }

    @Nullable
    Hold clean() {
        if (free && !armed.under() && facts.offhandEmpty() && Cleaning.needed(def, s) && facts.cleaningKit()) {
            free = false;
            return new Hold(GunActions.Kind.CLEAN, Cleaning.TICKS);
        }
        return null;
    }

    boolean barrel() {
        if (free && !armed.under() && def.maintenance().modularBarrel() && def.barrel().quickChange()
                && facts.spareBarrel(def)) {
            free = false;
            return true;
        }
        return false;
    }

    /** Clip of the unload; null => nothing to unload. */
    @Nullable
    GunAction unload() {
        GunDef w = armed.def();
        GunState ws = armed.state();
        if (!free || w.disposable() != null
                || (GunLogic.internalFeed(w) ? ws.internal().isEmpty() : ws.mag().isEmpty())) {
            return null;
        }
        free = false;
        return !GunLogic.internalFeed(w) && !GunActions.seatedBoxed(ws) && ActionTimes.has(w, GunAction.BELT_REMOVE)
                ? GunAction.BELT_REMOVE : GunAction.UNLOAD;
    }

    boolean mode() {
        GunDef w = armed.def();
        GunState ws = armed.state();
        if (!free || w.fireModes().size() <= 1) {
            return false;
        }
        modeFrom = ws.mode();
        modeTo = GunLogic.nextMode(w, ws).mode();
        modeUntil = now + (ActionTimes.ticks(w, GunAction.MODE_SWITCH) + ShotPrediction.MAX_RTT_TICKS) / 20F;
        free = false;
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
     * in the bolt: 2nd cycle would eject a live round.
     */
    boolean cycle(boolean clicked, boolean autoCycle) {
        GunState ws = armed.state();
        if (cycleUntil != 0 && (ws.bolt() != Bolt.SPENT || now > cycleUntil)) {
            cycleUntil = 0;
        }
        boolean cycle = autoCycle && act == null && ws.bolt() == Bolt.SPENT && cycleUntil == 0 || clicked;
        if (!cycle || !free || armed.def().action() != GunDef.Action.MANUAL) {
            return false;
        }
        cycleUntil = now + (ActionTimes.ticks(armed.def(), GunAction.CYCLE) + ShotPrediction.MAX_RTT_TICKS) / 20F;
        free = false;
        return true;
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
