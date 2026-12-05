package com.wf.mineassault.fire;

import com.wf.ahf.lagcomp.EntityHistory;
import com.wf.ahf.lagcomp.RttProbe;
import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.ahf.stance.StanceRequest;
import com.wf.ahf.stance.StanceState;
import com.wf.mineassault.aim.AdsRamp;
import com.wf.mineassault.aim.BreathHold;
import com.wf.mineassault.aim.Deadzone;
import com.wf.mineassault.aim.Sway;
import com.wf.mineassault.aim.WalkSway;
import com.wf.mineassault.aim.WeightServer;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.aim.BreathHoldState;
import com.wf.mineassault.aim.SpreadKey;
import com.wf.mineassault.pack.BreathHoldTime;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.core.api.Seeded;
import com.wf.wflib.recoil.api.ShotLedger;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.RocketEntity;
import com.wf.wflib.round.api.Rounds;
import com.wf.wflib.sway.api.PainSway;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Server half of the fire netcode: validate each {@link FireShot} shot, consume, launch, ack. Server thread only.
 * Sway / recoil recomputed from server-known state; what the server cannot know (WFWeight load, the owner's ADS ramp
 * phase) widens the accepted band instead.
 */
public final class ServerFire {
    /** Beyond the deadzone cap: frame-vs-tick recoil sampling, pain/fatigue sync lag. */
    static final float SLACK_DEG = 0.75F;
    /** Owner ADS ramp vs the server's, ticks: intent and shot share a connection, not a tick. */
    static final int ADS_JITTER_TICKS = 3;
    /** Packets per 50 ms of wall, and the burst a stalled connection may deliver at once. */
    static final double PACKET_BURST = 10;
    /** Shot budget burst: this many ticks of the gun's rpm, + 1. */
    static final double SHOT_BURST_TICKS = 10;
    private static final SecureRandom KEYS = new SecureRandom();
    private static final boolean WEIGHT = ModList.get().isLoaded("wfweight");

    public enum Verdict {FIRED, MALFORMED, SEQ, CLOCK, RATE, NO_GUN, BLOCKED, BUSY, CADENCE, DIRECTION, ORIGIN, EMPTY,
        NO_LOCK, JAMMED, MISFIRE}

    private static final Map<UUID, Shooter> SHOOTERS = new HashMap<>();
    private static final Map<ServerPlayer, List<ShotAck>> ACKS = new IdentityHashMap<>();

    private ServerFire() {
    }

    static final class Shooter {
        final long spreadKey = KEYS.nextLong();
        int nextSeq;
        int rolls;
        long lastClientTick = Long.MIN_VALUE;
        final FireMath.ClientClock clock = new FireMath.ClientClock();
        final FireMath.Budget packets = new FireMath.Budget();
        final FireMath.Budget shots = new FireMath.Budget();
        /** Ticks the stored rest has lacked support. */
        int restStale;
        double lastShot = Double.NaN;
        /** Ticks the last shot's cycle took ({@code CycleRate.interval}); NaN => the gun's fastest (just equipped). */
        double lastInterval = Double.NaN;
        /** {@code CycleRate.string} of the last shot. */
        int string;
        int slot = -1;
        Item item;
        /** Underbarrel selected at the last {@link #equip}. */
        boolean under;
        final ShotLedger ring = new ShotLedger(2, 20);
        final FireMath.AdsTrack ads = new FireMath.AdsTrack();
        final BreathHold breathHold = new BreathHold();
        Item breathItem;
        int breathSlot = -1;
        long breathSwayGraceUntil;
        Vec3 lastPos;
        boolean moving;
        /** Ticks since {@link #moving}. */
        int stillAge = WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS + 1;
        boolean onGround = true;
        /** Ticks since the last ground contact edge (either direction), saturating. */
        int landAge = WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS + 1;
        boolean crouch;
        /** Ticks since {@link #crouch} changed. */
        int crouchAge;

        /** Client rule: shot index + recoil restart when the held item, slot or armed weapon changes. */
        void equip(ServerPlayer p) {
            int sel = p.getInventory().selected;
            ItemStack held = p.getMainHandItem();
            Item now = held.getItem();
            boolean u = now instanceof GunItem && Underbarrel.selected(Guns.state(held)) != null;
            if (sel != slot || now != item || u != under) {
                slot = sel;
                item = now;
                under = u;
                lastInterval = Double.NaN;
                ring.reset();
                ads.reset();
            }
        }
    }

    private static Shooter shooter(ServerPlayer p) {
        Shooter st = SHOOTERS.get(p.getUUID());
        if (st == null) {
            st = new Shooter();
            SHOOTERS.put(p.getUUID(), st);
            PacketDistributor.sendToPlayer(p, new SpreadKey(st.spreadKey));
        }
        return st;
    }

    /** The server validates stamina, duration, cooldown, and forced release; the client never supplies a timer. */
    public static void breathHold(ServerPlayer player, boolean pressed) {
        Shooter state = shooter(player);
        long now = player.level().getGameTime();
        updateBreathHold(player, state, now);
        long overrunCooldown = BreathHoldTime.parseTicks(ServerConfig.BREATH_HOLD_OVERRUN_COOLDOWN.get(), true);
        if (pressed) {
            if (state.breathHold.press(now,
                    BreathHoldTime.parseTicks(ServerConfig.BREATH_HOLD_TIME.get(), false),
                    breathEligible(player, state))) {
                state.breathItem = player.getMainHandItem().getItem();
                state.breathSlot = player.getInventory().selected;
            }
        } else {
            boolean wasActive = state.breathHold.active();
            state.breathHold.release(now, overrunCooldown);
            if (wasActive) state.breathSwayGraceUntil = now + BreathHold.GRACE_TICKS;
            state.breathItem = null;
            state.breathSlot = -1;
        }
        sendBreathHoldState(player, state, now);
    }

    private static boolean breathEligible(ServerPlayer player, Shooter state) {
        Item held = player.getMainHandItem().getItem();
        if (Gates.inactive(player) || Gates.blocked(player)
                || !(held instanceof GunItem)) return false;
        if (state.breathHold.active() && (state.breathItem != held
                || state.breathSlot != player.getInventory().selected)) return false;
        return !WEIGHT || WeightServer.staminaFraction(player) >= ServerConfig.BREATH_HOLD_MIN_STAMINA.get().floatValue();
    }

    private static void updateBreathHold(ServerPlayer player, Shooter state, long now) {
        if (!state.breathHold.active()) return;
        long cooldown = BreathHoldTime.parseTicks(ServerConfig.BREATH_HOLD_OVERRUN_COOLDOWN.get(), true);
        if (state.breathHold.update(now, breathEligible(player, state), cooldown)) {
            state.breathSwayGraceUntil = now + BreathHold.GRACE_TICKS;
            state.breathItem = null;
            state.breathSlot = -1;
            sendBreathHoldState(player, state, now);
        }
    }

    private static void sendBreathHoldState(ServerPlayer player, Shooter state, long now) {
        PacketDistributor.sendToPlayer(player, new BreathHoldState(state.breathHold.active(),
                state.breathHold.releaseRequired(), state.breathHold.remainingHold(now),
                state.breathHold.remainingCooldown(now)));
    }

    /**
     * One verdict per shot; acks queued for {@link #onServerTick}. Seq: equal => in order; ahead => refused and
     * resynced forward; behind (replay) => refused, expected seq kept. Client ticks strictly rise per packet.
     */
    public static List<Verdict> handle(ServerPlayer p, FireShot f) {
        return handle(p, f, System.nanoTime());
    }

    /** Test seam: {@code now} = wall clock for the client clock and the budgets. */
    public static List<Verdict> handle(ServerPlayer p, FireShot f, long now) {
        Shooter st = shooter(p);
        updateBreathHold(p, st, p.level().getGameTime());
        Verdict packet = null;
        if (f.seq() != st.nextSeq) {
            if (f.seq() - st.nextSeq > 0) {
                st.nextSeq = f.seq() + f.shots().size();
            }
            packet = Verdict.SEQ;
        } else {
            st.nextSeq += f.shots().size();
            if (f.clientTick() <= st.lastClientTick) {
                packet = Verdict.CLOCK;
            } else if (!st.packets.take(now, 1, PACKET_BURST)) {
                packet = Verdict.RATE;
            } else if (!st.clock.accept(f.clientTick(), now)) {
                packet = Verdict.CLOCK;
            } else {
                st.lastClientTick = f.clientTick();
            }
        }
        List<Verdict> out = new ArrayList<>(f.shots().size());
        List<ShotAck> acks = ACKS.computeIfAbsent(p, k -> new ArrayList<>());
        for (int i = 0; i < f.shots().size(); i++) {
            Launch l = packet != null ? Launch.refused(packet) : fire(p, st, f, i, now, false);
            out.add(l.verdict);
            if (acks.size() < ShotAck.Batch.MAX_ACKS) {
                acks.add(new ShotAck(f.seq() + i, l.verdict == Verdict.FIRED, l.keys));
            }
        }
        return out;
    }

    /**
     * Harness: one trigger pull for a scripted (clientless) player along its look, now. Same gun state, ammunition,
     * cadence, jams, recoil bookkeeping, FX and launch (owner = shooter, so kills are attributed) as a client shot;
     * skips only the client-input checks (seq, clock, aim residual, sight flex), which have no client to come from.
     */
    public static Verdict scriptedFire(ServerPlayer p) {
        Shooter st = shooter(p);
        long tick = p.level().getGameTime();
        Vec3 muzzle = p.getLookAngle().scale(0.5);
        FireShot f = new FireShot(st.nextSeq++, tick, EntityHistory.broadcastTick(p.serverLevel()), List.of(
                new FireShot.Shot(0, 0, 0, (float) muzzle.x, (float) muzzle.y, (float) muzzle.z)));
        return fire(p, st, f, 0, System.nanoTime(), true).verdict;
    }

    private record Launch(Verdict verdict, long[] keys) {
        static final long[] NONE = new long[0];

        static Launch refused(Verdict v) {
            return new Launch(v, NONE);
        }
    }

    private static Launch fire(ServerPlayer p, Shooter st, FireShot f, int i, long nowNanos, boolean scripted) {
        FireShot.Shot s = f.shots().get(i);
        if (!s.finite()) {
            return Launch.refused(Verdict.MALFORMED);
        }
        ItemStack gun = p.getMainHandItem();
        if (!(gun.getItem() instanceof GunItem g)) {
            return Launch.refused(Verdict.NO_GUN);
        }
        Gates.Refusal no = Gates.refusal(p, Gates.Activity.FIRE);
        if (no != null) {
            return Launch.refused(switch (no) {
                case INACTIVE -> Verdict.NO_GUN;
                case BLOCKED -> Verdict.BLOCKED;
                case OWN_ACTION, SWITCHING, OTHERS -> Verdict.BUSY;
            });
        }
        st.equip(p);
        GunDef host = g.def();
        GunState hs = Guns.state(gun);
        Underbarrel.Armed armed = Underbarrel.armed(host, hs);
        GunDef def = armed.def();
        GunState gs = armed.state();
        double t = f.clientTick() + (double) s.subTick();
        double interval = CycleRate.fastest(def, gs);
        if (!FireMath.cadenceOk(st.lastShot, t, Double.isNaN(st.lastInterval) ? interval : st.lastInterval)) {
            return Launch.refused(Verdict.CADENCE);
        }
        // Every shot past cadence costs a token, refused or not: rate in wall time, and aimOk cost, stay bounded.
        if (!st.shots.take(nowNanos, 1 / interval, SHOT_BURST_TICKS / interval + 1)) {
            return Launch.refused(Verdict.RATE);
        }
        StanceState stance = AhfStance.get(p);
        Posture posture = AhfStance.posture(p);
        Rest rest = stance == null ? Rest.NONE : stance.rest();
        float fast = AdsRamp.step(host, hs, 0, 0);
        float lo = st.ads.lo(ADS_JITTER_TICKS, fast);
        float hi = st.ads.hi(ADS_JITTER_TICKS, fast);
        long seed = Seeded.playerSeed(p.getUUID());
        SightGeometry geometry = SightGeometry.active(host, hs);
        if (!scripted && !aimOk(p, st, def, t, s, posture, rest, lo, hi, seed)
                || !scripted && !SightDynamics.matches(geometry.selection(), LEAD_LO, LEAD_HI, DRIFT_LO, DRIFT_HI, s.sightYaw(),
                s.sightPitch())) {
            return Launch.refused(Verdict.DIRECTION);
        }
        Vec3 origin = ShotRules.origin(p, s, host);
        if (origin == null) {
            return Launch.refused(Verdict.ORIGIN);
        }
        Entity lock = null;
        if (def.guided() != null) {
            lock = ShotModes.MODES.require(ShotModes.GUIDED).lock(p, def);
            if (lock == null && def.guided().requireLock()) {
                return Launch.refused(Verdict.NO_LOCK);
            }
        }
        long tick = p.level().getGameTime();
        long shotSeed = FireMath.shotSeed(st.spreadKey, st.rolls);
        GunLogic.Shot shot = GunLogic.fire(def, gs, tick, shotSeed, Durability.on());
        if (shot == null) {
            return Launch.refused(gs.bolt() == Bolt.JAMMED ? Verdict.JAMMED : Verdict.EMPTY);
        }
        st.rolls++;
        if (shot.misfire()) {
            return Launch.refused(Verdict.MISFIRE);
        }
        Guns.set(gun, armed.put(hs, shot.after()));
        Round round = Round.of(shot.round());
        ServerGunFx.fired(p, def, shot.after(), GunLogic.roundsLeft(def, shot.after()) == 0, round);
        st.string = CycleRate.string(def, shot.after(), st.lastShot, t, st.string);
        st.lastShot = t;
        st.lastInterval = CycleRate.interval(def, shot.after(), shotSeed, st.string);
        float fatigue = WEIGHT ? WeightServer.fatigue(p) : 0, gap = st.ring.gap(t), exo = (float) Exo.recoilMul(p);
        float air = WalkSway.air(st.onGround, st.landAge);
        // Client moving = its last tick delta: moving or just stopped => variants span still / moving.
        boolean busy = !p.getOffhandItem().isEmpty();
        boolean m0 = st.moving && st.stillAge > ADS_JITTER_TICKS, m1 = st.moving || st.stillAge <= ADS_JITTER_TICKS;
        ShotRules.Kick k0 = ShotRules.kick(def, shot.after(), round, lo, posture, rest, fatigue, gap, air, m0, busy, exo);
        ShotRules.Kick k1 = ShotRules.kick(def, shot.after(), round, hi, posture, rest, fatigue, gap, air, m1, busy, exo);
        F4[0] = k0.pitch();
        F4[1] = k0.yaw();
        F4[2] = k1.pitch();
        F4[3] = k1.yaw();
        STRETCH[0] = k0.stretch();
        STRETCH[1] = k1.stretch();
        st.ring.add(t, F4, STRETCH);
        boolean moving = st.moving;
        float c0 = ShotRules.cone(def, gs, round, posture, lo, moving, air, tick, Durability.on());
        float c1 = ShotRules.cone(def, gs, round, posture, hi, moving, air, tick, Durability.on());
        float cone = Math.clamp(f.shots().get(i).cone(), Math.min(c0, c1), Math.max(c0, c1));
        long[] keys = launch(p, f, i, shotSeed, def, gs, geometry, round, cone, origin, lock);
        if (def.disposable() != null && GunLogic.roundsLeft(def, shot.after()) == 0) {
            ResourceLocation spent = def.disposable().spent();
            p.getInventory().setItem(p.getInventory().selected,
                    spent == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(spent)));
        }
        NeoForge.EVENT_BUS.post(new ShotFired(p, origin));
        return new Launch(Verdict.FIRED, keys);
    }

    private static final float[] PATTERN = new float[2];
    private static final float[] PAIN = new float[2];
    private static final float[] LEAD_LO = new float[2];
    private static final float[] LEAD_HI = new float[2];
    private static final float[] DRIFT_LO = new float[2];
    private static final float[] DRIFT_HI = new float[2];
    private static final float[] F4 = new float[4];
    private static final float[] STRETCH = new float[2];

    /**
     * {@code |offset - pain - recoil lead - a * pattern| <= cap + slack (+ WalkSway.BOUND walking)} for some sway
     * amplitude {@code a} in range; stored and current rest braced differently => either one's fatigue.
     */
    private static boolean aimOk(ServerPlayer p, Shooter st, GunDef def, double t, FireShot.Shot s, Posture posture,
                                 Rest rest, float adsLo, float adsHi, long seed) {
        float fat = WEIGHT ? WeightServer.fatigue(p) : 0;
        Rest now = Rests.SOLVER.get().target(p, rest == Rest.BIPOD);
        boolean plantedBipod = rest == Rest.BIPOD || now == Rest.BIPOD;
        PAIN[0] = PAIN[1] = 0;
        if (!plantedBipod) PainSway.wobble(PainSway.intensity(p, false) * PainSway.amplitudeDeg(), t, seed, PAIN);
        st.ring.lead(def.recoil().profile(), seed, t, 0, LEAD_LO);
        st.ring.lead(def.recoil().profile(), seed, t, 1, LEAD_HI);
        st.ring.drift(def.recoil().profile(), seed, t, 0, DRIFT_LO);
        st.ring.drift(def.recoil().profile(), seed, t, 1, DRIFT_HI);
        float dx = s.dYaw() - PAIN[0] - (LEAD_LO[0] + LEAD_HI[0]) / 2;
        float dy = s.dPitch() - PAIN[1] - (LEAD_LO[1] + LEAD_HI[1]) / 2;
        float leadSlack = (float) Math.hypot(LEAD_LO[0] - LEAD_HI[0], LEAD_LO[1] - LEAD_HI[1]) / 2;
        float f0 = Sway.fatigue(rest, fat), f1 = Sway.fatigue(now, fat);
        boolean breathHeld = st.breathHold.active()
                || p.level().getGameTime() < st.breathSwayGraceUntil;
        float exo = (float) Exo.swayMul(p);
        float exoLo = Math.min(exo, 1), exoHi = Math.max(exo, 1);
        float res = residual(st, t, dx, dy, posture, rest, now, adsLo, adsHi, seed, f0, breathHeld, exoLo, exoHi);
        if (f1 != f0) {
            res = Math.min(res, residual(st, t, dx, dy, posture, rest, now, adsLo, adsHi, seed, f1,
                    breathHeld, exoLo, exoHi));
        }
        float walk = (st.stillAge <= WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS ? WalkSway.BOUND : 0)
                + (st.landAge <= WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS ? WalkSway.IMPACT_BOUND : 0);
        float turn = ServerConfig.TURN_INERTIA_MULTIPLIER.get() > 0 ? Deadzone.TURN_LAG_DEG : 0;
        return res <= ServerConfig.DEADZONE_CAP.get().floatValue() + SLACK_DEG + leadSlack + walk + turn;
    }

    private static float residual(Shooter st, double t, float dx, float dy, Posture posture, Rest rest, Rest now,
                                  float adsLo, float adsHi, long seed, float fatigue, boolean breathHeld,
                                  float exoLo, float exoHi) {
        float loadMax = WEIGHT ? Sway.LOAD_CAP : 0;
        float rMin = Math.min(Sway.restFactor(rest), Sway.restFactor(now));
        float rMax = Math.max(Sway.restFactor(rest), Sway.restFactor(now));
        boolean recent = st.crouchAge <= ADS_JITTER_TICKS;
        float aMin = breathHeld ? 0
                : Sway.amplitude(adsHi, Sway.postureFactor(posture, st.crouch || recent), rMin, 0, fatigue) * exoLo;
        float aMax = Sway.amplitude(adsLo, Sway.postureFactor(posture, st.crouch && !recent), rMax, loadMax, fatigue)
                * exoHi;
        Sway.pattern(fatigue, t, seed, PATTERN);
        return FireMath.residual(dx, dy, PATTERN[0], PATTERN[1], aMin, aMax);
    }

    /** Harness (single player reads it): last launch {@code {aim, zeroed, spread, origin}}, world. */
    public static final Vec3[] LAST = new Vec3[4];

    private static long[] launch(ServerPlayer p, FireShot f, int i, long seed, GunDef def, GunState gs,
                                 SightGeometry geometry, Round rd, float cone, Vec3 origin, @Nullable Entity lock) {
        ServerLevel level = p.serverLevel();
        FireShot.Shot s = f.shots().get(i);
        int seq = f.seq() + i;
        Vec3 aim = Vec3.directionFromRotation(p.getXRot() + s.dPitch(), p.getYRot() + s.dYaw());
        Vec3 carrier = ShotRules.carrier(p);
        if (def.guided() != null) {
            return new long[]{ShotModes.MODES.require(ShotModes.GUIDED).launch(p, def, origin, aim.normalize(), carrier, lock)
                    .getId()};
        }
        long[] keys = new long[rd.pellets()];
        ShotRules.Launch l = ShotRules.launch(def, gs, rd);
        KineticPreset preset = l.preset();
        if (rd.motor() != null) {
            Vec3 dir = Zeroing.sighted(geometry, preset, aim, l.speed(),
                    origin.subtract(p.getEyePosition()), s.sightYaw(), s.sightPitch()).dir();
            LAST[0] = aim.normalize();
            LAST[1] = dir;
            LAST[2] = FireMath.spread(dir, cone, seed, 0);
            LAST[3] = origin;
            for (int k = 0; k < keys.length; k++) {
                keys[k] = RocketEntity.fire(level, preset, origin, FireMath.spread(dir, cone, seed, k), 0, carrier, p,
                        null, null).getId();
            }
            return keys;
        }
        long now = EntityHistory.broadcastTick(level);
        int rewind = (int) (now - RttProbe.boundViewTick(p, f.viewTick(), now));
        Vec3 dir = Zeroing.sighted(geometry, preset, aim, l.speed(), origin.subtract(p.getEyePosition()),
                s.sightYaw(), s.sightPitch()).dir();
        LAST[0] = aim.normalize();
        LAST[1] = dir;
        LAST[2] = FireMath.spread(dir, cone, seed, 0);
        LAST[3] = origin;
        for (int k = 0; k < keys.length; k++) {
            keys[k] = Rounds.launch(level, preset, origin, l.pellet(dir, cone, seed, k, carrier), p, null, l.damage(),
                    rewind, seq);
        }
        return keys;
    }

    /** Equip tracking, ADS bounds, rest support, motion; then acks, after this tick's inventory sync went out. */
    public static void onServerTick(ServerTickEvent.Post e) {
        MinecraftServer server = e.getServer();
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer p : level.players()) {
                track(p);
            }
        }
        flushAcks();
    }

    static void track(ServerPlayer p) {
        if (p instanceof FakePlayer) {
            return;
        }
        ItemStack held = p.getMainHandItem();
        Shooter st = SHOOTERS.get(p.getUUID());
        if (!(held.getItem() instanceof GunItem g)) {
            if (st != null) {
                updateBreathHold(p, st, p.level().getGameTime());
                st.equip(p);
            }
            return;
        }
        if (st == null) {
            st = shooter(p);
        }
        st.equip(p);
        updateBreathHold(p, st, p.level().getGameTime());
        CookOff.tick(p);
        GunState gs = Guns.state(held);
        StanceState stance = AhfStance.get(p);
        boolean blocked = Gates.blocked(p);
        if (stance != null && !blocked) {
            rest(p, st, stance);
        }
        boolean refused = Gates.adsRefused(p, g.def(), gs);
        if (stance != null && stance.ads() && (blocked || refused)) {
            AhfStance.request(p, StanceRequest.of(stance).withAds(false, stance.aimYaw(), stance.aimPitch()));
        }
        boolean target = stance != null && stance.ads() && !blocked && !refused;
        float fatigue = WEIGHT ? WeightServer.fatigue(p) : 0;
        st.ads.tick(target, AdsRamp.step(g.def(), gs, 0, fatigue),
                AdsRamp.step(g.def(), gs, WEIGHT ? Sway.LOAD_CAP : 0, fatigue));
        Vec3 pos = p.position();
        st.moving = st.lastPos != null && ShotRules.moving(pos.x - st.lastPos.x, pos.z - st.lastPos.z);
        st.lastPos = pos;
        boolean ground = p.onGround();
        st.landAge = ground == st.onGround ? Math.min(st.landAge + 1, WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS + 1) : 0;
        st.onGround = ground;
        st.stillAge = st.moving ? 0 : Math.min(st.stillAge + 1, WalkSway.SETTLE_TICKS + ADS_JITTER_TICKS + 1);
        boolean crouch = p.isCrouching();
        st.crouchAge = crouch == st.crouch ? st.crouchAge + 1 : 0;
        st.crouch = crouch;
    }

    /**
     * Rest is the owner's request; support lost for more than {@link #ADS_JITTER_TICKS} (owner's own downgrade in
     * flight) => the server downgrades it (a client never releasing BIPOD kept its sway and recoil band).
     */
    private static void rest(ServerPlayer p, Shooter st, StanceState stance) {
        Rest stored = stance.rest();
        if (stored == Rest.NONE) {
            st.restStale = 0;
            return;
        }
        Rest now = Rests.SOLVER.get().target(p, stored == Rest.BIPOD);
        if (Sway.restFactor(now) <= Sway.restFactor(stored)) {
            st.restStale = 0;
            return;
        }
        if (++st.restStale > ADS_JITTER_TICKS) {
            st.restStale = 0;
            AhfStance.request(p, StanceRequest.of(stance).withRest(now));
        }
    }

    public static void flushAcks() {
        if (ACKS.isEmpty()) {
            return;
        }
        ACKS.forEach((p, list) -> {
            if (!list.isEmpty()) {
                PacketDistributor.sendToPlayer(p, new ShotAck.Batch(SHOOTERS.get(p.getUUID()).rolls, list));
            }
        });
        ACKS.clear();
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        SHOOTERS.remove(e.getEntity().getUUID());
        ACKS.remove(e.getEntity());
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        SHOOTERS.clear();
        ACKS.clear();
    }

    /** Test seam: sight {@code [yaw, pitch]} an honest client reports at {@code t} (client ticks), envelope mid. */
    public static void sight(ServerPlayer p, double t, float[] out) {
        Shooter st = SHOOTERS.get(p.getUUID());
        GunDef host = ((GunItem) p.getMainHandItem().getItem()).def();
        GunState hs = Guns.state(p.getMainHandItem());
        GunDef def = Underbarrel.armed(host, hs).def();
        long seed = Seeded.playerSeed(p.getUUID());
        float[] leadLo = new float[2], leadHi = new float[2], driftLo = new float[2], driftHi = new float[2];
        if (st != null) {
            st.ring.lead(def.recoil().profile(), seed, t, 0, leadLo);
            st.ring.lead(def.recoil().profile(), seed, t, 1, leadHi);
            st.ring.drift(def.recoil().profile(), seed, t, 0, driftLo);
            st.ring.drift(def.recoil().profile(), seed, t, 1, driftHi);
        }
        Sights.Sight sight = SightGeometry.active(host, hs).selection();
        float[] lo = new float[2], hi = new float[2];
        SightDynamics.angles(sight, leadLo[0], leadLo[1], driftLo[0], driftLo[1], lo);
        SightDynamics.angles(sight, leadHi[0], leadHi[1], driftHi[0], driftHi[1], hi);
        out[0] = (lo[0] + hi[0]) / 2;
        out[1] = (lo[1] + hi[1]) / 2;
    }

    /** Test seam: a fresh session for {@code p} (seq 0, clock unanchored). */
    public static void forget(ServerPlayer p) {
        SHOOTERS.remove(p.getUUID());
        ACKS.remove(p);
    }
}
