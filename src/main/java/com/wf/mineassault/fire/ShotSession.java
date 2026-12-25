package com.wf.mineassault.fire;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.aim.AdsRamp;
import com.wf.mineassault.aim.Sway;
import com.wf.mineassault.aim.SwayTuning;
import com.wf.mineassault.aim.WalkSway;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.recoil.api.ShotLedger;
import com.wf.wflib.sway.api.PainSway;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * One shooter's fire session, server: seq, client clock, budgets, cadence, ADS band, motion history, recoil ring,
 * rolls. World facts arrive as values ({@link Tick}, {@link Shot}); world queries through {@link World}, asked only
 * when the verdict order reaches them. Times: client ticks.
 */
final class ShotSession {
    /** Beyond the deadzone cap: frame-vs-tick recoil sampling, pain/fatigue sync lag. */
    static final float SLACK_DEG = 0.75F;
    /** Owner ADS ramp vs the server's, ticks: intent and shot share a connection, not a tick. */
    static final int ADS_JITTER_TICKS = 3;
    /** Packets per 50 ms of wall, and the burst a stalled connection may deliver at once. */
    static final double PACKET_BURST = 10;
    /** Shot budget burst: this many ticks of the gun's rpm, + 1. */
    static final double SHOT_BURST_TICKS = 10;
    private static final int AGE_CAP = WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS + 1;

    final long spreadKey;
    private int nextSeq;
    private int rolls;
    private long lastClientTick = Long.MIN_VALUE;
    private final FireMath.ClientClock clock = new FireMath.ClientClock();
    private final FireMath.Budget packets = new FireMath.Budget();
    private final FireMath.Budget shots = new FireMath.Budget();
    private double lastShot = Double.NaN;
    /** Ticks the last shot's cycle took ({@code CycleRate.interval}); NaN => the gun's fastest (just equipped). */
    private double lastInterval = Double.NaN;
    /** {@code CycleRate.string} of the last shot. */
    private int string;
    @Nullable
    private Object armed;
    private final ShotLedger ring = new ShotLedger(2, 20);
    private final TriggerClock trigger = new TriggerClock();
    private final TriggerClock altTrigger = new TriggerClock();
    /** Wall nanos the last press of {@link #trigger} / {@link #altTrigger} arrived. */
    private long pressWall, altPressWall;
    private double lastEdge = Double.NEGATIVE_INFINITY;
    /** Rounds of the running volley still owed at {@link #volleyT}. */
    private int volleyLeft;
    private double volleyT = Double.NaN;
    private final FireMath.AdsTrack ads = new FireMath.AdsTrack();
    private boolean moving;
    /** Ticks {@link #moving} has held. */
    private int moveAge;
    /** {@link WalkSway#air} of the last ticks. */
    private final float[] airs = new float[ADS_JITTER_TICKS + 1];
    private int airAt;
    /** Ticks since {@link #moving}. */
    private int stillAge = AGE_CAP;
    private boolean onGround = true;
    /** Ticks since the last ground contact edge (either direction), saturating. */
    private int landAge = AGE_CAP;
    private boolean crouch;
    /** Ticks since {@link #crouch} changed. */
    private int crouchAge;

    ShotSession(long spreadKey) {
        this.spreadKey = spreadKey;
    }

    /** One server tick. {@code armed}: held slot + item + underbarrel selected (equality); {@code ads*}: ramp steps. */
    record Tick(Object armed, boolean adsTarget, float adsFast, float adsSlow, double dx, double dz, boolean onGround,
                boolean crouch) {
    }

    /**
     * Shooter facts at a shot or cook-off. {@code rest}: stance's; {@code pain}: wobble amplitude deg; {@code loadCap}:
     * {@link Sway#LOAD_CAP} when WFWeight runs, else 0.
     */
    /**
     * {@code swayExo}: exo x one-hand x exo-stabilised {@link Sway#gun}. {@code moving}, {@code onGround}: right now,
     * which {@link #tick} sees only at the tick's end.
     */
    record Body(Posture posture, Rest rest, float fatigue, float pain, float swayExo, float recoilExo,
                boolean breathHeld, boolean offhandBusy, float loadCap, SwayTuning sway, boolean moving,
                boolean onGround) {
    }

    /**
     * {@code t}: client tick + sub-tick; {@code aimCap}: deadzone cap + turn lag, deg; {@code tick}: game time;
     * {@code alt}: alt-fire shot.
     */
    record Shot(Object armed, GunDef host, GunState hostState, FireShot.Shot shot, double t, Body body, float aimCap,
                long tick, long playerSeed, boolean durability, boolean scripted, boolean alt) {
    }

    interface World {
        /** Support solved now for the stance's {@code stored} rest ({@link Rests#SOLVER}). */
        Rest restNow(Rest stored);

        /** {@link ShotRules#origin}; null => refused. */
        @Nullable
        Vec3 origin();

        /** Guided {@code def}'s lock; null => none. */
        @Nullable
        Entity lock(GunDef def);
    }

    /**
     * {@code weapon}: armed before the shot; {@code shot.after()}: to store. {@code charge}: charge trigger's 0..1, else
     * 1.
     */
    record Fired(Underbarrel.Armed weapon, GunLogic.Shot shot, Round round, SightGeometry geometry, Vec3 origin,
                 @Nullable Entity lock, long seed, float cone, Mechanics.Effective effective, float charge) {
    }

    /** {@code fired} non-null iff {@code FIRED}. */
    record Judged(ServerFire.Verdict verdict, @Nullable Fired fired) {
        static Judged refused(ServerFire.Verdict v) {
            return new Judged(v, null);
        }
    }

    int rolls() {
        return rolls;
    }

    /** Armed weapon changed => cadence, recoil ring, ADS band restart (client rule). */
    void equip(@Nullable Object armed) {
        if (!Objects.equals(armed, this.armed)) {
            this.armed = armed;
            lastInterval = Double.NaN;
            ring.reset();
            ads.reset();
            trigger.reset();
            altTrigger.reset();
            volleyLeft = 0;
        }
    }

    TriggerClock trigger(boolean alt) {
        return alt ? altTrigger : trigger;
    }

    /**
     * Owner's trigger edge / held tick; false => refused (clock, out of order). {@code armedTrigger}: the trigger it
     * drives (spin rates).
     */
    boolean trigger(Object armed, boolean alt, boolean down, long clientTick, Mechanics.Trigger armedTrigger,
                    long nowNanos) {
        equip(armed);
        if (clientTick < lastEdge || !clock.accept(clientTick, nowNanos)) {
            return false;
        }
        lastEdge = clientTick;
        TriggerClock tc = trigger(alt);
        if (down && !tc.down()) {
            if (alt) {
                altPressWall = nowNanos;
            } else {
                pressWall = nowNanos;
            }
        }
        tc.edge(down, clientTick, armedTrigger);
        return true;
    }

    void tick(Tick k) {
        equip(k.armed());
        ads.tick(k.adsTarget(), k.adsFast(), k.adsSlow());
        moving = ShotRules.moving(k.dx(), k.dz());
        landAge = k.onGround() == onGround ? Math.min(landAge + 1, AGE_CAP) : 0;
        onGround = k.onGround();
        stillAge = moving ? 0 : Math.min(stillAge + 1, AGE_CAP);
        moveAge = moving ? Math.min(moveAge + 1, AGE_CAP) : 0;
        airs[airAt++ % airs.length] = WalkSway.air(onGround, landAge);
        crouchAge = k.crouch() == crouch ? crouchAge + 1 : 0;
        crouch = k.crouch();
    }

    /**
     * Packet header; null => judge its shots. Seq: equal => in order; ahead => refused and resynced forward; behind
     * (replay) => refused, expected seq kept. Client ticks strictly rise per packet.
     */
    @Nullable
    ServerFire.Verdict packet(int seq, int count, long clientTick, long nowNanos) {
        if (seq != nextSeq) {
            if (seq - nextSeq > 0) {
                nextSeq = seq + count;
            }
            return ServerFire.Verdict.SEQ;
        }
        nextSeq += count;
        if (clientTick <= lastClientTick) {
            return ServerFire.Verdict.CLOCK;
        }
        if (!packets.take(nowNanos, 1, PACKET_BURST)) {
            return ServerFire.Verdict.RATE;
        }
        if (!clock.accept(clientTick, nowNanos)) {
            return ServerFire.Verdict.CLOCK;
        }
        lastClientTick = clientTick;
        return null;
    }

    /** Scripted shot's seq: in order, no packet check. */
    int scriptedSeq() {
        return nextSeq++;
    }

    /**
     * CADENCE (volley rounds at its instant exempt), RATE, TRIGGER, DIRECTION (not scripted), ORIGIN, NO_LOCK, then
     * the roll: EMPTY / JAMMED, MISFIRE, FIRED.
     */
    Judged judge(Shot f, World world, long nowNanos) {
        equip(f.armed());
        Underbarrel.Armed weapon = Underbarrel.armed(f.host(), f.hostState());
        GunDef def = weapon.def();
        GunState gs = weapon.state();
        double t = f.t();
        if (f.alt() && !def.mechanics().altShot()) {
            return Judged.refused(ServerFire.Verdict.MALFORMED);
        }
        Mechanics.Effective eff = def.mechanics().effective(gs.mode(), f.alt());
        if (eff.delivery().held()) {
            return Judged.refused(ServerFire.Verdict.MALFORMED);
        }
        double interval = CycleRate.fastest(def, gs);
        boolean inVolley = volleyLeft > 0 && t == volleyT;
        if (!inVolley && !FireMath.cadenceOk(lastShot, t, Double.isNaN(lastInterval) ? interval : lastInterval)) {
            return Judged.refused(ServerFire.Verdict.CADENCE);
        }
        // Every shot past cadence costs a token, refused or not: rate in wall time, and aimOk cost, stay bounded.
        if (!shots.take(nowNanos, eff.volley() / interval, eff.volley() * (SHOT_BURST_TICKS / interval + 1))) {
            return Judged.refused(ServerFire.Verdict.RATE);
        }
        TriggerClock tc = trigger(f.alt());
        if (!f.scripted() && !inVolley && !triggerOk(eff.trigger(), tc, t, f.alt() ? altPressWall : pressWall,
                nowNanos)) {
            return Judged.refused(ServerFire.Verdict.TRIGGER);
        }
        Body b = f.body();
        float fast = AdsRamp.step(f.host(), f.hostState(), 0, 0);
        float lo = ads.lo(ADS_JITTER_TICKS, fast);
        float hi = ads.hi(ADS_JITTER_TICKS, fast);
        SightGeometry geometry = SightGeometry.active(f.host(), f.hostState());
        if (!f.scripted() && !aimOk(def, f, world.restNow(b.rest()), lo, hi, geometry.selection())) {
            return Judged.refused(ServerFire.Verdict.DIRECTION);
        }
        Vec3 origin = world.origin();
        if (origin == null) {
            return Judged.refused(ServerFire.Verdict.ORIGIN);
        }
        Entity lock = null;
        if (def.guided() != null) {
            lock = world.lock(def);
            if (lock == null && def.guided().requireLock()) {
                return Judged.refused(ServerFire.Verdict.NO_LOCK);
            }
        }
        long seed = FireMath.shotSeed(spreadKey, rolls);
        GunLogic.Shot shot = GunLogic.fire(def, gs, f.tick(), seed, f.durability());
        if (shot == null) {
            return Judged.refused(gs.bolt() == Bolt.JAMMED ? ServerFire.Verdict.JAMMED : ServerFire.Verdict.EMPTY);
        }
        rolls++;
        if (shot.misfire()) {
            return Judged.refused(ServerFire.Verdict.MISFIRE);
        }
        Round round = Round.of(shot.round());
        float charge = eff.trigger() instanceof Mechanics.Trigger.Charge c && !f.scripted()
                ? (float) tc.charge(t, c) : 1;
        if (inVolley) {
            volleyLeft--;
        } else {
            volleyLeft = eff.volley() - 1;
            volleyT = t;
            string = CycleRate.string(def, shot.after(), lastShot, t, string);
            lastShot = t;
            lastInterval = CycleRate.interval(def, shot.after(), seed, string);
            if (volleyLeft == 0) {
                tc.shot(eff.trigger(), gs.mode(), f.alt());
            }
        }
        if (inVolley && volleyLeft == 0) {
            tc.shot(eff.trigger(), gs.mode(), f.alt());
        }
        kick(def, shot.after(), round, ShotRules.loadedKg(f.host(), f.hostState(), weapon, shot.after()), t, b, lo,
                hi);
        float cone = cone(def, gs, round, f, lo, hi);
        return new Judged(ServerFire.Verdict.FIRED, new Fired(weapon, shot, round, geometry, origin, lock, seed, cone,
                eff, charge));
    }

    /**
     * The owner's cone, held to what it could have been: ADS band x moving x airborne, each now or within
     * {@link #ADS_JITTER_TICKS}. Any other cone than the owner's sends the round off its predicted line.
     */
    private float cone(GunDef def, GunState gs, Round round, Shot f, float lo, float hi) {
        Body b = f.body();
        float airLo = WalkSway.air(b.onGround(), onGround ? landAge + 1 : 0), airHi = airLo;
        for (float air : airs) {
            airLo = Math.min(airLo, air);
            airHi = Math.max(airHi, air);
        }
        boolean still = !b.moving() || moveAge <= ADS_JITTER_TICKS, walked = b.moving() || stillAge <= ADS_JITTER_TICKS;
        float min = Float.MAX_VALUE, max = 0;
        for (int i = 0; i < 8; i++) {
            boolean walk = (i & 1) != 0;
            if (walk ? !walked : !still) {
                continue;
            }
            float c = ShotRules.cone(def, gs, round, b.posture(), (i & 2) != 0 ? hi : lo, walk, (i & 4) != 0 ? airHi : airLo,
                    f.tick(), f.durability(), b.offhandBusy());
            min = Math.min(min, c);
            max = Math.max(max, c);
        }
        return Math.clamp(f.shot().cone(), min, max);
    }

    /**
     * {@code t} at or past the owner's readiness ({@link TriggerClock#allows}); the press arrived at least that long
     * (less {@link #ADS_JITTER_TICKS}) of wall time ago: a backdated press edge buys nothing.
     */
    private static boolean triggerOk(Mechanics.Trigger trig, TriggerClock tc, double t, long pressWall, long nowNanos) {
        if (trig instanceof Mechanics.Trigger.Instant) {
            return true;
        }
        if (!tc.allows(trig, t)) {
            return false;
        }
        double need = trig instanceof Mechanics.Trigger.Charge c ? tc.charge(t, c) * c.time() * 20 : tc.ready(trig)
                - tc.pressT();
        return Double.isNaN(need) || nowNanos - pressWall >= (need - ADS_JITTER_TICKS) * FireMath.NANOS_PER_TICK;
    }


    /**
     * Cook-off of the held host weapon, recoil as the owner plays it: reference shot at {@code t} (owner's clock when
     * the event reaches it); clock unanchored => none.
     */
    void cookOff(Object armed, GunDef def, GunState after, double t, Body b) {
        equip(armed);
        if (Double.isNaN(t)) {
            return;
        }
        float fast = AdsRamp.step(def, after, 0, 0);
        kick(def, after, null, (float) Weights.gun(def, after), t, b, ads.lo(ADS_JITTER_TICKS, fast),
                ads.hi(ADS_JITTER_TICKS, fast));
    }

    /** Owner's clock now: anchor + wall time since; NaN before the first packet. */
    double clientTick(long nowNanos) {
        return clock.tick(nowNanos);
    }

    /** Ring entry over ADS lo / hi x moving variants (client moving = its last tick delta: just stopped spans). */
    private void kick(GunDef def, GunState after, @Nullable Round round, float loadedKg, double t, Body b, float lo,
                      float hi) {
        float gap = ring.gap(t), air = WalkSway.air(onGround, landAge);
        boolean m0 = moving && stillAge > ADS_JITTER_TICKS, m1 = moving || stillAge <= ADS_JITTER_TICKS;
        ShotRules.Kick k0 = ShotRules.kick(def, after, round, loadedKg, lo, b.posture(), b.rest(), b.fatigue(), gap, air, m0,
                b.offhandBusy(), b.recoilExo());
        ShotRules.Kick k1 = ShotRules.kick(def, after, round, loadedKg, hi, b.posture(), b.rest(), b.fatigue(), gap, air, m1,
                b.offhandBusy(), b.recoilExo());
        ring.add(t, new float[]{k0.pitch(), k0.yaw(), k1.pitch(), k1.yaw()}, new float[]{k0.stretch(), k1.stretch()});
    }

    /** Recoil lead + sight drift of the ring at {@code t}, low / high ADS band. */
    private record Lead(float[] leadLo, float[] leadHi, float[] driftLo, float[] driftHi) {
    }

    private Lead lead(GunDef def, long seed, double t) {
        Lead l = new Lead(new float[2], new float[2], new float[2], new float[2]);
        ring.lead(def.recoil().profile(), seed, t, 0, l.leadLo());
        ring.lead(def.recoil().profile(), seed, t, 1, l.leadHi());
        ring.drift(def.recoil().profile(), seed, t, 0, l.driftLo());
        ring.drift(def.recoil().profile(), seed, t, 1, l.driftHi());
        return l;
    }

    /**
     * {@code |offset - pain - recoil lead - a * pattern| <= cap + slack (+ WalkSway.BOUND walking)} for some sway
     * amplitude {@code a} in range; stored and current rest braced differently => either one's fatigue. Sight angles
     * within the ring's flex / drift envelope.
     */
    private boolean aimOk(GunDef def, Shot f, Rest now, float adsLo, float adsHi, Sights.Sight sight) {
        Body b = f.body();
        FireShot.Shot s = f.shot();
        double t = f.t();
        float[] pain = new float[2];
        if (b.rest() != Rest.BIPOD && now != Rest.BIPOD) {
            PainSway.wobble(b.pain(), t, f.playerSeed(), pain);
        }
        Lead l = lead(def, f.playerSeed(), t);
        float dx = s.dYaw() - pain[0] - (l.leadLo()[0] + l.leadHi()[0]) / 2;
        float dy = s.dPitch() - pain[1] - (l.leadLo()[1] + l.leadHi()[1]) / 2;
        float leadSlack = (float) Math.hypot(l.leadLo()[0] - l.leadHi()[0], l.leadLo()[1] - l.leadHi()[1]) / 2;
        float f0 = Sway.fatigue(b.rest(), b.fatigue()), f1 = Sway.fatigue(now, b.fatigue());
        float exoLo = Math.min(b.swayExo(), 1), exoHi = Math.max(b.swayExo(), 1);
        float res = residual(t, dx, dy, b, now, adsLo, adsHi, f.playerSeed(), f0, exoLo, exoHi);
        if (f1 != f0) {
            res = Math.min(res, residual(t, dx, dy, b, now, adsLo, adsHi, f.playerSeed(), f1, exoLo, exoHi));
        }
        float walk = (stillAge <= WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS ? WalkSway.BOUND : 0)
                + (landAge <= WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS ? WalkSway.IMPACT_BOUND : 0);
        return res <= f.aimCap() + SLACK_DEG + leadSlack + walk
                && SightDynamics.matches(sight, l.leadLo(), l.leadHi(), l.driftLo(), l.driftHi(), s.sightYaw(),
                s.sightPitch());
    }

    private float residual(double t, float dx, float dy, Body b, Rest now, float adsLo, float adsHi, long seed,
                           float fatigue, float exoLo, float exoHi) {
        float rMin = Math.min(Sway.restFactor(b.rest()), Sway.restFactor(now));
        float rMax = Math.max(Sway.restFactor(b.rest()), Sway.restFactor(now));
        boolean recent = crouchAge <= ADS_JITTER_TICKS;
        float aMin = b.breathHeld() ? 0
                : Sway.amplitude(adsHi, Sway.postureFactor(b.posture(), crouch || recent), rMin, 0, fatigue, b.sway()) * exoLo;
        float aMax = Sway.amplitude(adsLo, Sway.postureFactor(b.posture(), crouch && !recent), rMax, b.loadCap(),
                fatigue, b.sway()) * exoHi;
        float[] pattern = new float[2];
        Sway.pattern(fatigue, t, seed, pattern);
        return FireMath.residual(dx, dy, pattern[0], pattern[1], aMin, aMax);
    }

    /** Sight {@code [yaw, pitch]} an honest client reports at {@code t}, envelope mid. */
    void sight(GunDef def, Sights.Sight sight, long playerSeed, double t, float[] out) {
        Lead l = lead(def, playerSeed, t);
        float[] lo = new float[2], hi = new float[2];
        SightDynamics.angles(sight, l.leadLo()[0], l.leadLo()[1], l.driftLo()[0], l.driftLo()[1], lo);
        SightDynamics.angles(sight, l.leadHi()[0], l.leadHi()[1], l.driftHi()[0], l.driftHi()[1], hi);
        out[0] = (lo[0] + hi[0]) / 2;
        out[1] = (lo[1] + hi[1]) / 2;
    }
}
