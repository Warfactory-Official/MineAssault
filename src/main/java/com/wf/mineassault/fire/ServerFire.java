package com.wf.mineassault.fire;

import com.wf.ahf.lagcomp.EntityHistory;
import com.wf.ahf.lagcomp.RttProbe;
import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.Rest;
import com.wf.ahf.stance.StanceRequest;
import com.wf.ahf.stance.StanceState;
import com.wf.mineassault.aim.*;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.BreathHoldTime;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.api.feature.Features;
import com.wf.mineassault.pack.api.feature.GunFeature;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.core.api.Seeded;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.security.SecureRandom;
import java.util.*;

/**
 * Server half of the fire netcode: per player {@link ShotSession} fed from the world, consume, launch, ack. Server
 * thread only. Sway / recoil recomputed from server-known state; what the server cannot know (WFWeight load, the
 * owner's ADS ramp phase) widens the accepted band instead.
 */
public final class ServerFire {
    private static final SecureRandom KEYS = new SecureRandom();
    private static final boolean WEIGHT = ModList.get().isLoaded("wfweight");

    public enum Verdict {FIRED, MALFORMED, SEQ, CLOCK, RATE, NO_GUN, BLOCKED, BUSY, CADENCE, DIRECTION, ORIGIN, EMPTY,
        NO_LOCK, JAMMED, MISFIRE, TRIGGER}

    private static final Map<UUID, Shooter> SHOOTERS = new HashMap<>();
    private static final Map<ServerPlayer, List<ShotAck>> ACKS = new IdentityHashMap<>();

    private ServerFire() {
    }

    static final class Shooter {
        final ShotSession session = new ShotSession(KEYS.nextLong());
        /** Ticks the stored rest has lacked support. */
        int restStale;
        final BreathHold breathHold = new BreathHold();
        final HeldFire.State held = new HeldFire.State();
        Item breathItem;
        int breathSlot = -1;
        long breathSwayGraceUntil;
        Vec3 lastPos;
        /** Where the shooter stood at this tick's last shot packet: several client ticks can arrive in one of ours. */
        @Nullable
        Vec3 shotPos;
        long sprintAt = Long.MIN_VALUE / 2;
    }

    /** {@link ShotSession} equip key. */
    private record Armed(int slot, Item item, boolean under) {
    }

    private static Armed armed(ServerPlayer p) {
        ItemStack held = p.getMainHandItem();
        return new Armed(p.getInventory().selected, held.getItem(),
                held.getItem() instanceof GunItem && Underbarrel.selected(Guns.state(held)) != null);
    }

    private static Shooter shooter(ServerPlayer p) {
        Shooter st = SHOOTERS.get(p.getUUID());
        if (st == null) {
            st = new Shooter();
            SHOOTERS.put(p.getUUID(), st);
            PacketDistributor.sendToPlayer(p, new SpreadKey(st.session.spreadKey));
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
     * One verdict per shot ({@link ShotSession#packet}, {@link ShotSession#judge}); acks: {@link #onServerTick}.
     * {@code now}: arrival, wall clock.
     */
    public static List<Verdict> handle(ServerPlayer p, FireShot f, long now) {
        Shooter st = shooter(p);
        updateBreathHold(p, st, p.level().getGameTime());
        Verdict packet = st.session.packet(f.seq(), f.shots().size(), f.clientTick(), now);
        List<Verdict> out = new ArrayList<>(f.shots().size());
        List<ShotAck> acks = ACKS.computeIfAbsent(p, k -> new ArrayList<>());
        for (int i = 0; i < f.shots().size(); i++) {
            Launch l = packet != null ? Launch.refused(packet) : fire(p, st, f, i, now, false);
            out.add(l.verdict);
            if (acks.size() < ShotAck.Batch.MAX_ACKS) {
                acks.add(new ShotAck(f.seq() + i, l.verdict == Verdict.FIRED, l.keys));
            }
        }
        st.shotPos = p.position();
        return out;
    }

    /** Owner trigger edge / held tick ({@link TriggerInput}); refused input dropped. {@code now}: arrival, wall clock. */
    public static void trigger(ServerPlayer p, TriggerInput in, long now) {
        ItemStack held = p.getMainHandItem();
        if (!in.finite() || !(held.getItem() instanceof GunItem g)) {
            return;
        }
        Underbarrel.Armed a = Underbarrel.armed(g.def(), Guns.state(held));
        Mechanics m = a.def().mechanics();
        if (in.alt() && !m.altShot()) {
            return;
        }
        Shooter st = shooter(p);
        Mechanics.Effective eff = m.effective(a.state().mode(), in.alt());
        boolean was = st.session.trigger(in.alt()).down();
        if (!st.session.trigger(armed(p), in.alt(), in.down(), in.clientTick(), eff.trigger(), now)) {
            return;
        }
        SoundSpec spin = in.down() == was ? null : GunSoundKeys.spin(a.def(), eff.trigger(), in.down());
        if (spin != null) {
            ServerGunFx.sound(p, spin);
        }
        if (eff.delivery().held()) {
            HeldFire.input(st.held, p, in);
        }
    }

    /** Alt-fire key: the def's {@code altFire.feature}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void altFeature(ServerPlayer p) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g) || Gates.refusal(p, Gates.Activity.FIRE) != null) {
            return;
        }
        GunDef def = Underbarrel.armed(g.def(), Guns.state(held)).def();
        Mechanics.AltFire alt = def.mechanics().alt();
        if (alt == null || alt.feature() == null) {
            return;
        }
        var c = def.mechanics().features().get(alt.feature());
        ((GunFeature) c.feature()).alt(p, held, def, c.config());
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
        FireShot f = new FireShot(st.session.scriptedSeq(), tick, EntityHistory.broadcastTick(p.serverLevel()), List.of(
                new FireShot.Shot(0, 0, 0, (float) muzzle.x, (float) muzzle.y, (float) muzzle.z)));
        return fire(p, st, f, 0, System.nanoTime(), true).verdict;
    }

    private record Launch(Verdict verdict, long[] keys) {
        static final long[] NONE = new long[0];

        static Launch refused(Verdict v) {
            return new Launch(v, NONE);
        }
    }

    private static Launch fire(ServerPlayer p, Shooter st, FireShot sent, int i, long nowNanos, boolean scripted) {
        if (!sent.shots().get(i).finite()) {
            return Launch.refused(Verdict.MALFORMED);
        }
        ItemStack gun = p.getMainHandItem();
        if (!(gun.getItem() instanceof GunItem g)) {
            return Launch.refused(Verdict.NO_GUN);
        }
        FireShot f = sent.bounded(turnCap(p, st, g.def()));
        FireShot.Shot s = f.shots().get(i);
        Gates.Refusal no = Gates.refusal(p, Gates.Activity.FIRE);
        if (no != null) {
            return Launch.refused(switch (no) {
                case INACTIVE -> Verdict.NO_GUN;
                case BLOCKED -> Verdict.BLOCKED;
                case OWN_ACTION, SWITCHING, OTHERS -> Verdict.BUSY;
            });
        }
        GunDef host = g.def();
        GunState hs = Guns.state(gun);
        ShotSession.Judged j = st.session.judge(new ShotSession.Shot(armed(p), host, hs, s,
                f.clientTick() + (double) s.subTick(), body(p, st), aimCap(), p.level().getGameTime(),
                Seeded.playerSeed(p.getUUID()), Durability.on(), scripted, f.alt()), world(p, s, host), nowNanos);
        ShotSession.Fired x = j.fired();
        if (x == null) {
            return Launch.refused(j.verdict());
        }
        GunDef def = x.weapon().def();
        GunState after = x.shot().after();
        Guns.set(gun, x.weapon().put(hs, after));
        ServerGunFx.fired(p, def, after, GunLogic.roundsLeft(def, after) == 0, x.round());
        long[] keys = launch(p, gun, f, i, x, def);
        if (def.disposable() != null && GunLogic.roundsLeft(def, after) == 0) {
            ResourceLocation spent = def.disposable().spent();
            p.getInventory().setItem(p.getInventory().selected,
                    spent == null ? ItemStack.EMPTY : new ItemStack(BuiltInRegistries.ITEM.get(spent)));
        }
        NeoForge.EVENT_BUS.post(new ShotFired(p, x.origin()));
        return new Launch(Verdict.FIRED, keys);
    }

    private static ShotSession.Body body(ServerPlayer p, Shooter st) {
        StanceState stance = AhfStance.get(p);
        SwayTuning tuning = SwayTuning.server();
        float exo = (float) Exo.swayMul(p);
        Vec3 last = st.shotPos != null ? st.shotPos : st.lastPos;
        return new ShotSession.Body(AhfStance.posture(p), stance == null ? Rest.NONE : stance.rest(),
                WEIGHT ? WeightServer.fatigue(p) : 0, PainSway.intensity(p, false) * PainSway.amplitudeDeg(),
                exo * gunSway(p, tuning, exo), (float) Exo.recoilMul(p),
                st.breathHold.active() || p.level().getGameTime() < st.breathSwayGraceUntil,
                !p.getOffhandItem().isEmpty(), WEIGHT ? Sway.LOAD_CAP : 0, tuning,
                last != null && ShotRules.moving(p.getX() - last.x, p.getZ() - last.z), p.onGround());
    }

    /** One-hand x exo-stabilised {@link Sway#gun}. */
    private static float gunSway(ServerPlayer p, SwayTuning t, float exo) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g)) {
            return 1;
        }
        GunState s = Guns.state(held);
        return Recoil.oneHand(g.def(), s, !p.getOffhandItem().isEmpty()).sway()
                * Sway.gun(Sway.gun(t, (float) Weights.gun(g.def(), s), g.def().swayLeverM()), exo);
    }

    private static float aimCap() {
        return ServerConfig.DEADZONE_CAP.get().floatValue()
                + (ServerConfig.TURN_INERTIA_MULTIPLIER.get() > 0 ? Deadzone.TURN_LAG_DEG : 0);
    }

    /** {@link FireShot.Shot#bounded} of {@code p} now: carry poses only out of a sprint or with blocks in the gun's reach. */
    private static float turnCap(ServerPlayer p, Shooter st, GunDef host) {
        if (p.isSprinting() || p.level().getGameTime() - st.sprintAt <= ShotRules.CARRY_TICKS) {
            return ShotRules.CARRY_TURN_DEG;
        }
        Vec3 eye = p.getEyePosition();
        AABB reach = new AABB(eye, eye.add(p.getLookAngle().scale(ShotRules.reach(host)))).inflate(ShotRules.ORIGIN_LATERAL);
        return p.level().noBlockCollision(p, reach) ? ShotRules.TURN_DEG : ShotRules.CARRY_TURN_DEG;
    }

    private static ShotSession.World world(ServerPlayer p, FireShot.Shot s, GunDef host) {
        return new ShotSession.World() {
            @Override
            public Rest restNow(Rest stored) {
                return Rests.SOLVER.get().target(p, stored == Rest.BIPOD);
            }

            @Override
            public Vec3 origin() {
                return ShotRules.origin(p, s, host);
            }

            @Override
            public Entity lock(GunDef def) {
                return ShotModes.MODES.require(ShotModes.GUIDED).lock(p, def);
            }
        };
    }

    /** {@link CookOff#fire} of the held host weapon: recoil on the ring at the owner's clock when the event lands. */
    static void cookedOff(ServerPlayer p, GunDef def, GunState after) {
        Shooter st = shooter(p);
        double t = st.session.clientTick(System.nanoTime()) + RttProbe.rttNanos(p) / FireMath.NANOS_PER_TICK;
        st.session.cookOff(armed(p), def, after, t, body(p, st));
    }

    /** Harness (single player reads it): last launch {@code {aim, zeroed, spread, origin}}, world. */
    public static final Vec3[] LAST = new Vec3[4];

    /** Delivery of {@code x}; {@link GunFeature#launch} first, {@link GunFeature#shot} after. */
    private static long[] launch(ServerPlayer p, ItemStack gun, FireShot f, int i, ShotSession.Fired x, GunDef def) {
        FireShot.Shot s = f.shots().get(i);
        Vec3 aim = s.barrel(p.getXRot(), p.getYRot());
        long[][] keys = {null};
        Features.each(def.mechanics().features(), GunFeature.class, (feature, config) -> {
            if (keys[0] == null) {
                keys[0] = launchHook(feature, p, gun, def, config, x.round(), x.origin(), aim, x.charge(), f.alt(), f.viewTick());
            }
        });
        if (keys[0] == null) {
            keys[0] = switch (x.effective().delivery()) {
                case Mechanics.Delivery.Guided g -> new long[]{ShotModes.MODES.require(ShotModes.GUIDED)
                        .launch(p, def, x.origin(), aim, ShotRules.carrier(p), x.lock()).getId()};
                case Mechanics.Delivery.Round r -> launchRounds(p, f, i, x, def, aim);
                case Mechanics.Delivery.Beam b -> throw new IllegalStateException("held delivery shot");
                case Mechanics.Delivery.Spray sp -> throw new IllegalStateException("held delivery shot");
            };
        }
        Features.each(def.mechanics().features(), GunFeature.class, (feature, config) ->
                shotHook(feature, p, gun, def, config, x.origin(), aim, x.charge(), keys[0]));
        return keys[0];
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static <C> long[] launchHook(GunFeature<C> f, ServerPlayer p, ItemStack gun, GunDef def, Object config,
                                         Round round, Vec3 origin, Vec3 dir, float charge, boolean alt, long viewTick) {
        return f.launch(p, gun, def, (C) config, round, origin, dir, charge, alt, viewTick);
    }

    @SuppressWarnings("unchecked")
    private static <C> void shotHook(GunFeature<C> f, ServerPlayer p, ItemStack gun, GunDef def, Object config,
                                     Vec3 origin, Vec3 dir, float charge, long[] launched) {
        f.shot(p, gun, def, (C) config, origin, dir, charge, launched);
    }

    private static long[] launchRounds(ServerPlayer p, FireShot f, int i, ShotSession.Fired x, GunDef def, Vec3 aim) {
        ServerLevel level = p.serverLevel();
        FireShot.Shot s = f.shots().get(i);
        int seq = f.seq() + i;
        long seed = x.seed();
        GunState gs = x.weapon().state();
        SightGeometry geometry = x.geometry();
        Round rd = x.round();
        float cone = x.cone();
        Vec3 origin = x.origin();
        Vec3 carrier = ShotRules.carrier(p);
        long[] keys = new long[rd.pellets()];
        ShotRules.Launch l = ShotRules.launch(def, gs, rd, x.effective().trigger(), x.charge());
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
                st.session.equip(armed(p));
            }
            return;
        }
        if (st == null) {
            st = shooter(p);
        }
        Armed armed = armed(p);
        st.session.equip(armed);
        if (p.isSprinting()) {
            st.sprintAt = p.level().getGameTime();
        }
        updateBreathHold(p, st, p.level().getGameTime());
        CookOff.tick(p);
        HeldFire.tick(p, st.session, st.held, held, g, aimCap(), turnCap(p, st, g.def()));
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
        Vec3 pos = p.position();
        Vec3 last = st.lastPos == null ? pos : st.lastPos;
        st.lastPos = pos;
        st.shotPos = null;
        st.session.tick(new ShotSession.Tick(armed, target, AdsRamp.step(g.def(), gs, 0, fatigue),
                AdsRamp.step(g.def(), gs, WEIGHT ? Sway.LOAD_CAP : 0, fatigue), pos.x - last.x, pos.z - last.z,
                p.onGround(), p.isCrouching()));
    }

    /**
     * Rest is the owner's request; support lost for more than {@link ShotSession#ADS_JITTER_TICKS} (owner's own
     * downgrade in flight) => the server downgrades it (a client never releasing BIPOD kept its sway and recoil band).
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
        if (++st.restStale > ShotSession.ADS_JITTER_TICKS) {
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
                PacketDistributor.sendToPlayer(p, new ShotAck.Batch(SHOOTERS.get(p.getUUID()).session.rolls(), list));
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
        (st == null ? new ShotSession(0) : st.session).sight(Underbarrel.armed(host, hs).def(),
                SightGeometry.active(host, hs).selection(), Seeded.playerSeed(p.getUUID()), t, out);
    }

    /** Test seam: a fresh session for {@code p} (seq 0, clock unanchored). */
    public static void forget(ServerPlayer p) {
        SHOOTERS.remove(p.getUUID());
        ACKS.remove(p);
    }
}
