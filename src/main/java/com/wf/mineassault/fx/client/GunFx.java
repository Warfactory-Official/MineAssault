package com.wf.mineassault.fx.client;

import com.mojang.logging.LogUtils;
import com.wf.ahf.config.AhfConfig;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.fire.HeldFire;
import com.wf.mineassault.fx.GunEvent;
import com.wf.mineassault.fx.GunReport;
import com.wf.mineassault.fx.GunSound;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.fx.HitConfirm;
import com.wf.mineassault.fx.debug.FxProbe;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.GunDrawObservers;
import com.wf.mineassault.view.SpectateView;
import com.wf.mineassault.view.ThirdPersonGuns;
import com.wf.wflib.audio.api.Report;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.audio.api.client.Emitter;
import com.wf.wflib.audio.api.client.Reports;
import com.wf.wflib.audio.api.client.Voices;
import com.wf.wflib.fx.api.Replay;
import com.wf.wflib.fx.api.ReplayClock;
import com.wf.wflib.fx.api.WFLights;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Client gun FX per shooter entity: action sounds on their cue times, third-person body clips, muzzle FX
 * ({@link MuzzleFx}), fire tails. Local player: {@code LocalGun} calls in (prediction); others: {@link GunEvent}.
 * Client thread; time = client ticks. Others' sounds start after their travel time ({@link GunAudio}).
 */
public final class GunFx {
    private record Cue(int entity, float at, SoundSpec sound) {
    }

    private static final List<Cue> CUES = new ArrayList<>();

    private record Due(Player shooter, float at, GunDef def, GunState state, @Nullable ResourceLocation fired,
                       boolean last, @Nullable Round round) {
    }

    /** Local predicted shots inside the current tick, by {@link LocalGun#now} second. */
    private static final List<Due> DUE = new ArrayList<>();
    /** Others' events + sounds, held until the view tick ({@code lagCompInterpTicks} behind) reaches their stamp. */
    private static final ArrayDeque<Held> HELD = new ArrayDeque<>();
    static final int MAX_PENDING = 64;
    /** Last fire tail per shooter: a new shot's tail stops it, or dequeues it before its travel time. */
    private static final Int2ObjectOpenHashMap<SoundInstance> TAILS = new Int2ObjectOpenHashMap<>();
    /** Fire bodies per shooter: gun with {@code fireTail} => 1 (tail carries the decay), else {@link #BODIES}. */
    private static final Voices BODY = new Voices();
    static final int BODIES = 3;

    private record Held(long stamp, Runnable play) {
    }

    private static long ticks;
    private static final ReplayClock CLOCK = new ReplayClock();
    private static ClientLevel clockLevel;
    /** A held event this far behind the view tick is from a stretch the replay skipped, not one it is playing. */
    static final int STALE_TICKS = 20;

    private GunFx() {
    }

    /** Client seconds (ticks + partial). */
    static long tick() {
        return ticks;
    }

    /** Shooter id -> {@link #tick} up to which its held delivery counts as firing. */
    private static final Int2LongOpenHashMap HELD_UNTIL = new Int2LongOpenHashMap();

    private static void heldFor(int shooter, int ticks) {
        HELD_UNTIL.put(shooter, Math.max(HELD_UNTIL.get(shooter), tick() + ticks));
    }

    /** The local player's held delivery fired this tick. */
    public static void heldFiring(Player shooter) {
        heldFor(shooter.getId(), 1);
    }

    /** {@code shooter}'s held delivery is firing: own trigger this tick, others per the server's heldLoop sound. */
    public static boolean isHeldFiring(Entity shooter) {
        return HELD_UNTIL.get(shooter.getId()) >= tick();
    }

    public static float now(float pt) {
        return (ticks + pt) / 20F;
    }

    /** {@link #now} without its rounding (4 ms after 9 h): for frame-to-frame differences. */
    public static double exactNow(float pt) {
        return (ticks + (double) pt) / 20;
    }

    /** Harness: wall clock of local shot fx, ring by {@link FxProbe#shotsLocal}. */
    public static final long[] SHOT_NANOS = new long[64];

    /**
     * A shot from {@code shooter} (predicted local or a tracker's {@link GunEvent}) of variant {@code fired}: muzzle
     * FX, fire sound when local (others' travel as {@link GunSound}), tail.
     */
    public static void shot(Player shooter, GunDef def, GunState state, @Nullable ResourceLocation fired, boolean last,
                            boolean local, @Nullable Round round) {
        if (local) {
            SHOT_NANOS[FxProbe.PROBE.shotsLocal & (SHOT_NANOS.length - 1)] = System.nanoTime();
            FxProbe.PROBE.shotsLocal++;
        } else {
            FxProbe.PROBE.shotsEvent++;
        }
        boolean suppressed = GunSoundKeys.suppressed(def, state, Durability.client());
        if (local) {
            SoundSpec s = GunSoundKeys.fire(def, round, suppressed, last);
            if (s != null) {
                int id = shooter.getId(), cap = bodies(def);
                GunAudio.started(GunAudio.Kind.FIRE, RangedSounds.following(shooter, s),
                        i -> BODY.started(id, (Emitter) i, cap));
            }
        }
        SoundSpec tail = suppressed ? null : GunSoundKeys.fireTail(def, round);
        if (local && !suppressed && fired != null) {
            Reports.own(shooter.getId(), Report.of(Round.of(fired).calibre()), () -> RangedSounds.source(shooter), tail == null);
        }
        if (tail != null) {
            SoundInstance prev = TAILS.put(shooter.getId(), tail(shooter, tail, local));
            if (prev != null && !GunAudio.cancel(prev)) {
                Minecraft.getInstance().getSoundManager().stop(prev);
            }
        }
        if (last) {
            int id = shooter.getId();
            GunSoundKeys.segments(def, GunAction.FIRE_LAST, now(0), (at, s) -> CUES.add(new Cue(id, at, s)));
        }
        MuzzleFx.shot(shooter, def, state, fired);
        GunDrawObservers.OBSERVERS.values().forEach(o -> o.shot(shooter, def));
        ThirdPersonAnim.once(shooter, GunAction.FIRE);
        ThirdPersonGuns.shot(shooter, last);
    }

    /** Local predicted shot at {@link LocalGun#now} second {@code at}: its {@link #shot} once a frame's clock reaches it. */
    public static void shotAt(Player shooter, GunDef def, GunState state, ResourceLocation fired, boolean last,
                              float at, Round round) {
        if (at <= LocalGun.now(0)) {
            shot(shooter, def, state, fired, last, true, round);
        } else {
            DUE.add(new Due(shooter, at, def, state, fired, last, round));
        }
    }

    /** {@link #now} at the last frame or tick start, whichever later. */
    private static float latest;

    public static float latest() {
        return Math.max(latest, now(0));
    }

    /** Frame (partial tick {@code pt}) and tick: due local shots fire. */
    public static void due(float pt) {
        latest = now(pt);
        if (DUE.isEmpty()) {
            return;
        }
        float now = LocalGun.now(pt);
        for (int i = 0; i < DUE.size(); ) {
            Due d = DUE.get(i);
            if (d.at <= now) {
                DUE.remove(i);
                shot(d.shooter, d.def, d.state, d.fired, d.last, true, d.round);
            } else {
                i++;
            }
        }
    }

    private static SoundInstance tail(Player shooter, SoundSpec s, boolean local) {
        SoundInstance i = RangedSounds.following(shooter, s);
        if (local) {
            GunAudio.started(GunAudio.Kind.TAIL, i);
        } else {
            GunAudio.at(GunAudio.Kind.TAIL, i, s.delay(), "");
        }
        return i;
    }

    /** Action step started {@code delay} s from now: its sounds, what it throws out of the gun, the third-person body clip. */
    public static void action(Entity e, GunDef def, GunAction a, float delay) {
        action(e, def, a, delay, null);
    }

    /** {@code racked}: live round a {@code CHARGE} throws out; null => empty chamber. */
    public static void action(Entity e, GunDef def, GunAction a, float delay, @Nullable ResourceLocation racked) {
        float t = now(0) + delay;
        int id = e.getId();
        GunSoundKeys.step(def, a, t, (at, s) -> CUES.add(new Cue(id, at, s)));
        GunState held = e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem g
                ? Underbarrel.armed(g.def(), Guns.state(p.getMainHandItem())).state() : null;
        GunSoundEvents.action(def, a, held != null && held.chamber().isEmpty(), t, (at, s) -> CUES.add(new Cue(id, at, s)));
        eject(e, def, a, t, racked);
        if (e instanceof Player p && delay == 0) {
            ThirdPersonAnim.once(p, a);
        }
        ThirdPersonGuns.play(e, a, t);
    }

    /**
     * Cases / rounds step {@code a} throws out: a manual cycle or an unjam of a chambered round => that live cartridge;
     * else the kept spent cases (cycle, load, cylinder unload); an extractor's unload => the live ones too.
     */
    private static void eject(Entity e, GunDef def, GunAction a, float t, @Nullable ResourceLocation racked) {
        if (a == GunAction.CHARGE) {
            if (racked != null && def.action() != GunDef.Action.OPEN) {
                MuzzleFx.live(e, def, List.of(racked), late(def, t, a), seated(def));
            }
            return;
        }
        boolean cycle = a == GunAction.CYCLE, unload = a == GunAction.UNLOAD && GunLogic.cylinder(def);
        boolean unjam = a == GunAction.UNJAM && def.action() != GunDef.Action.OPEN;
        if (!cycle && !unload && !unjam && a != GunAction.LOAD_START && a != GunAction.LOAD_START_EMPTY) {
            return;
        }
        GunState s = e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem g
                ? weapon(g.def(), Guns.state(p.getMainHandItem()), def) : null;
        SemanticRig rig = def.semanticRig();
        boolean ride = (cycle || unjam) && seated(def);
        boolean chambered = s != null && s.chamber().isPresent() && (unjam || cycle
                && def.action() == GunDef.Action.MANUAL && s.bolt() == Bolt.READY
                && !MuzzleFx.holding(e.getId(), def.id()));
        if (chambered) {
            MuzzleFx.live(e, def, List.of(s.chamber().get()), unjam ? late(def, t, GunActions.UNJAM) : t, ride);
        } else if (!unjam) {
            MuzzleFx.release(e, def, s, t, ride);
        }
        if (unload && s != null && rig != null && rig.has(RigRole.EXTRACTOR)) {
            MuzzleFx.live(e, def, IntStream.range(0, s.internal().total()).mapToObj(s.internal()::at).toList(), t, false);
        }
    }

    /** Hand-paced strokes let go of the round anywhere in the clip: port fallback only after it. */
    private static float late(GunDef def, float t, GunAction... chain) {
        return seated(def) ? t + Math.max(0, ActionTimes.ticks(def, chain) / 20F - MuzzleFx.RIDE_GRACE) : t;
    }

    /** Armed state when {@code def} is the fitted underbarrel, else the host's. */
    private static GunState weapon(GunDef host, GunState s, GunDef def) {
        Underbarrel.Armed armed = Underbarrel.armed(host, s);
        return armed.def() == def ? armed.state() : s;
    }

    /** The view draws {@code def}'s chambered round on its bolt and hands it over ({@link MuzzleFx#rode}). */
    private static boolean seated(GunDef def) {
        SemanticRig rig = def.semanticRig();
        return rig != null && rig.has(RigRole.CHAMBER_SEAT) && def.action() != GunDef.Action.OPEN
                && !GunLogic.cylinder(def) && def.parts().roundNodes().isEmpty()
                && (rig.has(RigRole.BOLT) || rig.has(RigRole.SLIDE) || rig.has(RigRole.CHARGING_HANDLE));
    }

    /** Local load stopped: its cues from {@code delay} s on dropped. */
    public static void cancelAfter(Entity e, float delay) {
        int id = e.getId();
        float t = now(0) + delay;
        CUES.removeIf(c -> c.entity == id && c.at >= t);
    }

    /** Local action cancelled (server refusal / slot change): its pending sounds and cases dropped. */
    public static void cancel(Entity e) {
        int id = e.getId();
        CUES.removeIf(c -> c.entity == id);
        MuzzleFx.cancel(e);
    }


    public static void onEvent(GunEvent ev) {
        if (FxProbe.PROBE.log) {
            LogUtils.getLogger().info("MA_EVENT stamp={} entity={} action={} round={} gameTime={}",
                    ev.stamp(), ev.entity(), ev.action(), ev.round().orElse(null),
                    Minecraft.getInstance().level == null ? -1 : Minecraft.getInstance().level.getGameTime());
        }
        if (Replay.skipping()) {
            return;
        }
        Player self = Minecraft.getInstance().player;
        if (self != null && ev.entity() == self.getId() && !Replay.active()) {
            // Live: the client predicted its own shots and steps; co-op steps and cook-offs are new to it.
            if (ev.action() == GunAction.BELT_LINK || ev.action() == GunAction.BARREL_ASSIST) {
                LocalGun.ownAction(ev.action());
            } else if (ev.action() == GunAction.COOK_OFF) {
                LocalGun.cookOff(ev.round().orElse(null));
            }
            FxProbe.PROBE.eventsDroppedSelf++;
            return;
        }
        hold(new Held(ev.stamp(), () -> play(ev)));
    }

    /** {@code play} at the view tick reaching {@code stamp} (others' stamped events). */
    public static void at(long stamp, Runnable play) {
        hold(new Held(stamp, play));
    }

    private static void hold(Held h) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && h.stamp < mc.level.getGameTime() - AhfConfig.lagCompInterpTicks() - STALE_TICKS
                && Replay.active()) {
            FxProbe.PROBE.soundStale++;
            return;
        }
        if (HELD.size() >= MAX_PENDING) {
            HELD.poll().play.run();
        }
        HELD.add(h);
    }

    private static void play(GunEvent ev) {
        ClientLevel level = Minecraft.getInstance().level;
        Entity e = level == null ? null : level.getEntity(ev.entity());
        if (!(e instanceof Player p) || !(p.getMainHandItem().getItem() instanceof GunItem g)) {
            return;
        }
        Underbarrel.Armed a = Underbarrel.armed(g.def(), Guns.state(p.getMainHandItem()));
        SpectateView.onAction(p, ev.action());
        switch (ev.action()) {
            case FIRE, FIRE_LAST, COOK_OFF -> shot(p, a.def(), a.state(), ev.round().orElse(null),
                    ev.action() == GunAction.FIRE_LAST, false, null);
            case SWITCH_IN, SWITCH_OUT -> {
                GunDef w = Underbarrel.weapon(Guns.state(p.getMainHandItem()));
                if (w != null) action(p, w, ev.action(), 0);
            }
            default -> action(p, a.def(), ev.action(), 0, ev.round().orElse(null));
        }
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            reset();
            return;
        }
        checkClock();
        if (mc.isPaused()) {
            return;
        }
        ticks++;
        due(0);
        long view = mc.level.getGameTime() - AhfConfig.lagCompInterpTicks();
        while (!HELD.isEmpty() && HELD.peek().stamp <= view) {
            Held h = HELD.poll();
            if (!Replay.skipping()) {
                h.play.run();
            }
        }
        float now = now(0);
        CUES.removeIf(c -> {
            if (c.at > now) {
                return false;
            }
            Entity en = mc.level.getEntity(c.entity);
            if (en != null) {
                play(en, c.sound);
            }
            return true;
        });
        GunSoundEvents.tick(mc.level);
        MuzzleFx.onTick();
    }

    /**
     * Per frame and per tick: a replay seeked back (or swapped its level) => everything timed against the old clock
     * goes, lights included, before the next light collection reads it.
     */
    public static void checkClock() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        boolean swapped = level != clockLevel;
        clockLevel = level;
        if (CLOCK.rewound(level.getGameTime(), Replay.active()) || swapped) {
            reset();
        }
    }

    public static void reset() {
        WFLights.clear();
        CUES.clear();
        DUE.clear();
        HELD.clear();
        TAILS.clear();
        BODY.clear();
        GunSoundEvents.reset();
        MuzzleFx.reset();
        GunAudio.reset();
    }

    public static void play(Entity e, SoundSpec s) {
        play(e, s, GunAudio.Kind.ACTION);
    }

    /** Local player's sounds at once; others' after their travel time. */
    static void play(Entity e, SoundSpec s, GunAudio.Kind kind) {
        SoundInstance i = RangedSounds.following(e, s);
        if (e == Minecraft.getInstance().player) {
            GunAudio.started(kind, i);
        } else {
            GunAudio.at(kind, i, 0, "");
        }
    }

    /** Own held delivery's {@code heldLoop}: the server's copy skips the shooter ({@link #onSound}), so it plays here. */
    public static void heldLoop(Player shooter, GunDef def) {
        SoundSpec s = def.sounds().get("heldLoop");
        if (s != null) {
            GunAudio.started(GunAudio.Kind.FIRE, RangedSounds.following(shooter, s));
        }
    }

    /** Another player's fire sound (server-routed by range), with its shot's visuals, then its travel time. */
    public static void onSound(GunSound g) {
        FxProbe.PROBE.soundIn++;
        if (Replay.skipping()) {
            FxProbe.PROBE.soundSkipped++;
            return;
        }
        Player self = Minecraft.getInstance().player;
        if (self != null && g.shooter() == self.getId() && !Replay.active()) {
            return;
        }
        FxProbe.PROBE.soundQueued++;
        Entity shooter = Minecraft.getInstance().level == null ? null : Minecraft.getInstance().level.getEntity(g.shooter());
        if (shooter instanceof Player sp && sp.getMainHandItem().getItem() instanceof GunItem held) {
            SoundSpec loop = held.def().sounds().get("heldLoop");
            if (loop != null && loop.event().equals(g.event())) {
                heldFor(g.shooter(), HeldFire.LOOP_SOUND_TICKS + 2);
            }
        }
        hold(new Held(g.stamp(), () -> {
            FxProbe.PROBE.soundPlayed++;
            Entity e = Minecraft.getInstance().level == null ? null
                    : Minecraft.getInstance().level.getEntity(g.shooter());
            int cap = e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem gun
                    ? bodies(gun.def()) : BODIES;
            GunAudio.at(GunAudio.Kind.FIRE, RangedSounds.at(g), 0, "", i -> BODY.started(g.shooter(), (Emitter) i, cap));
        }));
    }

    /** Another shooter's {@link GunReport}, with its shot. */
    public static void onReport(GunReport g) {
        Player self = Minecraft.getInstance().player;
        if (Replay.skipping() || self != null && g.shooter() == self.getId() && !Replay.active()) {
            return;
        }
        hold(new Held(g.stamp(), () -> Reports.at(g.shooter(), g.report(), new Vec3(g.x(), g.y(), g.z()),
                GunAudio.now(0), g.tail())));
    }

    private static int bodies(GunDef def) {
        return def.sounds().containsKey("fireTail") ? 1 : BODIES;
    }

    /** Server-confirmed hit by the local player's round: held gun's {@code kill} > {@code hitHead} > {@code hit}. */
    public static void onHit(HitConfirm h) {
        Player p = Minecraft.getInstance().player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof GunItem g)) {
            return;
        }
        SoundSpec s = GunSoundKeys.hit(g.def(), h.kind());
        if (s != null) {
            GunAudio.started(GunAudio.Kind.HIT, RangedSounds.following(p, s));
        }
    }
}
