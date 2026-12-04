package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.norwood.ahf.client.StanceClient;
import com.norwood.ahf.config.AhfConfig;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.norwood.ahf.stance.StanceState;
import com.wf.mineassault.aim.AdsRamp;
import com.wf.mineassault.aim.AimState;
import com.wf.mineassault.aim.BreathHoldSway;
import com.wf.mineassault.aim.Deadzone;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.aim.RecoilPhysics;
import com.wf.mineassault.aim.Sway;
import com.wf.mineassault.aim.WalkSway;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.aim.client.WeightClient;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.attach.Bipods;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.attach.client.AttachScreen;
import com.wf.mineassault.attach.client.LoadPresetScreen;
import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.SightDynamics;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.fx.client.GunSoundEvents;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Cleaning;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.Service;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.aim.BreathHoldCommand;
import com.wf.mineassault.aim.BreathHoldState;
import com.wf.mineassault.fire.FireShot;
import com.wf.mineassault.gun.GunActionResult;
import com.wf.mineassault.gun.GunCommand;
import com.wf.mineassault.attach.GunTune;
import com.wf.mineassault.fire.ShotAck;
import com.wf.mineassault.aim.SpreadKey;
import com.wf.mineassault.attach.TuneResult;
import com.wf.mineassault.pack.BreathHoldTime;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.MagDraw;
import com.wf.mineassault.view.PipScope;
import com.wf.mineassault.view.ViewmodelMath;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.mineassault.view.debug.BarrelProbe;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Casing;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.core.api.Seeded;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.recoil.api.RecoilRing;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.client.ClientRounds;
import com.wf.wflib.sight.api.client.AimInput;
import com.wf.wflib.sight.api.client.ScopeMath;
import com.wf.wflib.sway.api.PainSway;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The local player's held gun: equip, keys, ADS, predicted timed actions and shots, aim offsets, recoil camera.
 * Client thread. {@link #clock}: client ticks in world, monotonic per session (pause stops it) = fire + sway time.
 * Shots predicted on an overlay state until every seq is acked: per ack batch, the stack's (server) state with the
 * still-unacked shots consumed again.
 */
public final class LocalGun {
    static final float SPRINT_RATE = 0.15F;
    static final float HUD_SHOW_S = 3.0F;
    static final float HUD_FADE_S = 0.6F;
    /** Degrees per {@code Entity.turn} unit. */
    private static final float TURN_DEG = 0.15F;
    private static final boolean WEIGHT = ModList.get().isLoaded("wfweight");

    /** Rebased to 0 on equip: float {@link #now} keeps sub-tick precision. */
    private static int ticks;
    private static long clock;
    private static int seq;
    private static int roll;
    /** Fire session's {@link SpreadKey}; unkeyed => one unspread prediction, re-aimed on adoption. */
    private static long spreadKey;
    private static boolean keyed;
    private static int unacked;
    /** Refused shots, session total. */
    private static int rejected;
    @Nullable
    private static GunState pred;
    private static double nextShot;
    /** Last shot's client time ({@code clock + sub}) and its {@code CycleRate.string}: same timeline the server sees. */
    private static double lastShotAt = Double.NaN;
    private static int string;
    private static boolean triggerWas;
    private static boolean triggerHeld;
    private static boolean breathKeyDown;
    private static boolean breathRequestSent;
    private static boolean breathHeld;
    private static final BreathHoldSway BREATH_SWAY = new BreathHoldSway();
    private static final WalkSway WALK_SWAY = new WalkSway();
    private static boolean wasOnGround = true;
    private static int landAge = WalkSway.LAND_TICKS;
    private static float fallSpeed;
    private static boolean breathReleaseRequired;
    private static long breathHoldLimitTicks = BreathHoldTime.DEFAULT_LIMIT_TICKS;
    private static long breathHoldOverrunCooldownTicks = BreathHoldTime.DEFAULT_OVERRUN_COOLDOWN_TICKS;
    private static float breathHoldMinStamina = 0.30F;
    /** Server {@code cycleAction} AUTOMATIC: spent manual action cycles once the fire clip ends. */
    private static boolean autoCycle = true;
    private static long breathHoldEndsAt;
    private static long breathCooldownUntil;
    private static int burstLeft;
    /** Misfire this pull: no more shots until the trigger is pressed again. */
    private static boolean misfired;
    private static final List<FireShot.Shot> SHOTS = new ArrayList<>();
    private static int slot = -1;
    @Nullable
    private static GunItem held;
    @Nullable
    private static GunAnimator anim;
    private static final AimInput rmb = new AimInput();
    private static boolean adsTarget;
    private static float ads;
    private static float adsO;
    private static float hold;
    private static float holdO;
    private static float sprint;
    private static float sprintO;
    /** Horizontal blocks moved sprinting on ground ({@link GunDef.Sprint#move} clock). */
    private static float stride;
    private static float strideO;
    /** Bipod deploy progress (clip scrub): up while rest is BIPOD, down while stowing. */
    private static float bipod;
    private static float bipodO;
    /** Selector position, fire-mode index (fractional while moving) -> {@code selector} layer. */
    private static float selector;
    private static float selectorO;
    /** Switch sent: selector heads for {@link #modeTo} until the synced mode leaves {@link #modeFrom} or the deadline. */
    @Nullable
    private static GunDef.FireMode modeFrom;
    @Nullable
    private static GunDef.FireMode modeTo;
    private static float modeUntil;
    /** Sent cycle not yet in the stack's bolt; 0 => none. Auto-cycle meanwhile => 2nd cycle ejects a live round. */
    private static float cycleUntil;
    /** Sprint two ticks back: the frame before a shot's tick lerps it (barrel off the aim there too). */
    private static float sprintOO;
    private static final float[] deadzone = new float[2];
    private static final float[] cam = new float[2];
    private static final float[] tmp = new float[2];
    private static final float[] tmp2 = new float[2];
    private static final AimState aim = new AimState();
    private static final Vector3f ORIGIN = new Vector3f();
    private static final float[] LEAD = new float[2];
    private static final float[] SIGHT_FLEX = new float[2];
    private static final float[] SIGHT_DRIFT = new float[2];
    /** Harness: last shot sent, {@code {dYaw, dPitch}} deg off the player rotation. */
    public static final float[] LAST_SHOT = new float[2];
    /** {@link #zeroed}: next round of state {@code zeroState}. */
    @Nullable
    private static GunState zeroState;
    @Nullable
    private static Round zeroRound;
    private static final RecoilRing recoil = new RecoilRing();
    /** Last shot's climb share taken off by posture / rest, 0..1 ({@link #punch(float)}). */
    private static float punch;
    /** Camera punch: share of that climb shown; spring rad/s, damping. */
    static final float PUNCH = 0.6F, PUNCH_OMEGA = 30, PUNCH_ZETA = 0.55F;
    /** Armed weapon ({@link Underbarrel}) of the last tick: recoil curves + sight flex. */
    @Nullable
    private static GunDef fireDef;
    /** Underbarrel selection last seen on the stack; change => recoil restarts (server ring rule). */
    private static boolean under;
    /** Tick clock, s, of the last {@link #under} change; hands blend over {@link #HOLD_S}. */
    private static float underAt = -1;
    static final float HOLD_S = 0.3F;
    /** Underbarrel switch sent: trigger held off until the stack shows {@link #underTo} or the deadline. */
    private static boolean underTo;
    private static float underUntil;
    /** Selected underbarrel's own clips (its attachment model); null => host armed. */
    @Nullable
    private static GunAnimator underAnim;
    private static long seed;
    /** Seconds at the start of the current frame ({@link #onFrame}). */
    private static float frameNow;
    /** Per sent packet (ring, one per tick): first seq, send tick -> {@link #rttTicks} on its ack. */
    private static final int[] SENT_SEQ = new int[64];
    private static final int[] SENT_TICK = new int[64];
    private static int packets;
    private static int ticksTotal;
    private static int rttTicks = 10;
    static final int MAX_RTT_TICKS = 40;
    static final int ADOPT_SLACK_TICKS = 2;
    private static float hudUntil = -1;
    /** RELOAD pressed with a magazine choice: tap => reload, hold => {@link MagSelect}; -1 none. */
    private static float reloadPressed = -1;
    /** Magazine the last predicted swap seats; read while a reload clip plays. */
    @Nullable
    private static MagDraw.Incoming incoming;
    /** UNLOAD pressed, server mag clear not yet synced: predict empty past the local clip's own end. */
    private static boolean unloadPending;
    /** Host magazine seated when the last predicted swap started; read while {@link #swapUntil} >= 0. */
    @Nullable
    private static MagRef swapFrom;
    /**
     * s: swap clip ended locally, server's swap not synced: {@link #incoming} shown seated until the host magazine
     * leaves {@link #swapFrom} or this passes (RTT + slack after the clip); -1 => none.
     */
    private static float swapUntil = -1;
    /** Takedown clip of the gun being put away (hotbar changed): drawn until {@link #holsterUntil}, then equip. */
    @Nullable
    private static ItemStack holstered;
    private static float holsterUntil;
    /** Takedown ended with use / attack still held: the new item stays inert until both are released. */
    private static boolean releaseAfterSwitch;

    private LocalGun() {
    }

    @Nullable
    public static GunItem held() {
        return held;
    }

    @Nullable
    public static GunAnimator animator() {
        return anim;
    }

    @Nullable
    public static GunAnimator underAnimator() {
        return underAnim;
    }

    /** Hands on the underbarrel's grips [0, 1] at {@code now}, smoothstep over {@link #HOLD_S}. */
    public static float underHold(float now) {
        float t = underAt < 0 ? 1 : Math.clamp((now - underAt) / HOLD_S, 0, 1);
        float e = t * t * (3 - 2 * t);
        return under ? e : 1 - e;
    }

    /** Underbarrel action {@code a}: its clips, host base held as long. */
    private static void underPlay(GunAction a, float now) {
        underAnim.play(a, now);
        anim.mirror(underAnim, now);
    }

    /** Armed underbarrel of {@code s} gets its animator (kept while the weapon stays); host => none. */
    private static void underAnimFor(GunDef def, GunState s, float now) {
        GunDef w = Underbarrel.armed(def, s).def();
        if (w == def) {
            underAnim = null;
        } else if (underAnim == null || underAnim.def() != w) {
            underAnim = new GunAnimator(w);
            underAnim.equip(false, now);
        }
    }

    /** Trigger state for looping viewmodel layers such as TACZ's minigun barrel spin. */
    public static boolean triggerHeld() {
        return triggerHeld;
    }

    @Nullable
    public static MagDraw.Incoming incoming() {
        return incoming;
    }

    public static boolean unloadPending() {
        return unloadPending;
    }

    public static boolean swapPending() {
        return swapUntil >= 0;
    }

    public static float now(float partialTick) {
        return (ticks + partialTick) / 20F;
    }

    /** Linear ADS progress at {@code pt}; sway + recoil take this, viewmodel + zoom ease it. */
    public static float ads(float pt) {
        return Mth.lerp(pt, adsO, ads);
    }

    public static float sprint(float pt) {
        return Mth.lerp(pt, sprintO, sprint);
    }

    public static float stride(float pt) {
        return Mth.lerp(pt, strideO, stride);
    }

    public static float bipod(float pt) {
        return Mth.lerp(pt, bipodO, bipod);
    }

    public static float selector(float pt) {
        return Mth.lerp(pt, selectorO, selector);
    }

    /** Stack in the slot {@link #held} was equipped from (hotbar may have moved since the last tick). */
    public static ItemStack equipped(LocalPlayer p) {
        return slot < 0 ? ItemStack.EMPTY : p.getInventory().getItem(slot);
    }

    /** Gun stack still drawn while its takedown plays (main hand already changed); null otherwise. */
    @Nullable
    public static ItemStack holstered() {
        return holstered;
    }

    /**
     * Current world zoom (FOV divisor): active sight's (blended while switching) x {@link #refZoom} eased by ADS; x RMB
     * hold zoom.
     */
    public static float zoom(float pt) {
        return ScopeMath.worldDivisor(SightControl.zoom(now(pt)), refZoom(), ViewmodelMath.ease(ads(pt)),
                AimInput.zoom(ViewmodelMath.ease(Mth.lerp(pt, holdO, hold))));
    }

    /** {@link ScopeMath#refZoom} of the configured FOV. */
    public static float refZoom() {
        return ScopeMath.refZoom(Minecraft.getInstance().options.fov().get(),
                ClientConfig.ADS_REFERENCE_FOV.get().floatValue());
    }

    /** {@link Sway#stanceFactor} of the last tick. */
    public static float stanceFactor() {
        return Sway.stanceFactor(aim);
    }

    /** Local player may start sprinting: no gun, or ADS neither wanted nor ramping. */
    public static boolean sprintAllowed() {
        return held == null || rmb.sprintAllowed(ads);
    }

    /** HUD opacity [0, 1]: timed actions and mag check show it, then it fades. */
    public static float hudAlpha(float now) {
        return hudUntil + HUD_FADE_S <= now ? 0 : now < hudUntil ? 1 : 1 - (now - hudUntil) / HUD_FADE_S;
    }

    /**
     * Held gun's state: predicted overlay while shots are unacked, else the stack's (server) state; unconfirmed sight
     * choices on top ({@link SightControl#tuned}).
     */
    public static GunState state(ItemStack stack) {
        GunState s = pred != null && stack.getItem() == held ? pred : Guns.state(stack);
        return stack.getItem() == held ? SightControl.tuned(s) : s;
    }

    /** What the trigger drives on the held gun ({@link #state} + its {@link Underbarrel} selection). */
    public static Underbarrel.Armed armed(ItemStack stack) {
        return Underbarrel.armed(held.def(), state(stack));
    }

    /** {@link WalkSway#air} of the local player. */
    public static float air() {
        return WalkSway.air(wasOnGround, landAge);
    }

    /** {@link WalkSway#shift} at {@code pt}, view m. */
    public static Vector3f walkShift(float pt, Vector3f out) {
        return WALK_SWAY.shift(clock + pt, out);
    }

    /** Weapon offset from the camera, degrees {@code [yaw, pitch]}: sway + deadzone + recoil lead. */
    public static void offset(Minecraft mc, float pt, float[] out) {
        offsetAt(clock + pt, ads(pt), out);
    }

    /**
     * Visual kick, view m (+y up, +z back): pitch kick through {@link RecoilRing#spring} (< 0 = forward overshoot).
     * Translation only: bore keeps the aim ({@code WeaponPose.OFF_AIM_DEG} gate), sight picture kept at ADS.
     */
    public static Vector3f kick(float pt, Vector3f out) {
        GunDef.Visual.Kick k = fireDef.recoil().visual().kick();
        float back = Math.clamp(k.gain() * recoil.spring(now(pt), RecoilRing.PITCH, k.omega(), k.zeta()), -k.max(), k.max());
        return out.set(0, back * k.rise(), back);
    }

    /**
     * Camera punch, deg up: the climb posture / rest took off the last shot ({@link #punch}) x {@link #PUNCH} through
     * a stiff spring; render only (aim, rounds unchanged).
     */
    public static float punch(float pt) {
        return held == null ? 0 : punch * PUNCH * recoil.spring(now(pt), RecoilRing.PITCH, PUNCH_OMEGA, PUNCH_ZETA);
    }

    /** Visual roll, deg clockwise, about a view-parallel axis ({@code WeaponPose.roll}): bore direction kept. */
    public static float kickRoll(float pt) {
        GunDef.Visual.Roll r = fireDef.recoil().visual().roll();
        return Math.clamp(r.gain() * recoil.spring(now(pt), RecoilRing.ROLL, r.omega(), r.zeta()), -r.max(), r.max());
    }

    /** Recoil lead part of {@link #offset}, deg {@code [yaw, pitch]}. */
    public static void lead(float[] out) {
        out[0] = out[1] = 0;
        recoil.lead(out);
        recoil.flipAt(fireDef.recoil().profile(), frameNow, out);
    }

    /**
     * ADS view lock: eased ADS x recoil lead, degrees {@code [yaw, pitch]}; the camera turns onto the weapon, rounds
     * unchanged. Deadzone, turn lag, sway stay on the gun (followed => deadzone invisible in ADS, user 2026-12-03).
     * Pistol brace: no cheek weld => eye holds, gun flips in the sight picture (user 2026-12-03: "mostly camera").
     */
    public static void sightFollow(float pt, float[] out) {
        out[0] = out[1] = 0;
        float w = held == null || fireDef.recoil().physics().brace() == GunDef.Brace.PISTOL ? 0
                : ViewmodelMath.ease(ads(pt));
        if (w <= 0) {
            return;
        }
        lead(out);
        out[0] *= w;
        out[1] *= w;
    }

    /** Same sight flex for the reticle and for a shot at {@code time} (client ticks). */
    public static void sightFlex(Sights.Sight sight, float time, float[] out) {
        recoil.leadAt(fireDef.recoil().profile(), time, LEAD);
        recoil.driftAt(fireDef.recoil().profile(), time, SIGHT_DRIFT);
        SightDynamics.angles(sight, LEAD[0], LEAD[1], SIGHT_DRIFT[0], SIGHT_DRIFT[1], out);
    }

    private static void offsetAt(double time, float adsNow, float[] out) {
        aim.ads = adsNow;
        aim.breathSwayScale = BREATH_SWAY.scale(time);
        Sway.sway(aim, time, seed, out);
        WALK_SWAY.add(time, out);
        recoil.lead(tmp);
        recoil.flipAt(fireDef.recoil().profile(), now(0) + (float) (time - clock) / 20F, tmp);
        out[0] += deadzone[0] + tmp[0];
        out[1] += deadzone[1] + tmp[1];
    }

    /**
     * Local rounds: every pellet leaves now along the server's spread ({@code ClientRounds.predict}) from
     * {@code origin} (eye -> muzzle, clipped as the server does); the server rounds of this seq adopt them in pellet
     * order, none within RTT + 2 ticks (refused) => gone. Rockets, guided: entity, not predicted.
     */
    private static void predict(LocalPlayer p, GunState s, GunDef def, SightGeometry geometry, Round rd, int shotSeq,
                                long seed, float[] off, Vec3 origin, float sightYaw, float sightPitch, float cone) {
        KineticPreset preset = KineticPresets.get(rd.id());
        if (rd.motor() != null || def.guided() != null || preset == null) {
            return;
        }
        double speed = BarrelVelocity.muzzleSpeed(preset, rd, def, s);
        Entity root = p.getRootVehicle();
        Vec3 at = ServerFire.clip(p, p.getEyePosition(), origin);
        Zeroing.Solution z = Zeroing.sighted(geometry, preset,
                Vec3.directionFromRotation(p.getXRot() + off[1], p.getYRot() + off[0]), speed,
                at.subtract(p.getEyePosition()), sightYaw, sightPitch);
        Vec3 carrier = root == p ? Vec3.ZERO : root.getDeltaMovement();
        // TODO: walking, first frames draw the round at the tick eye's muzzle, gun at the lerped eye: up to 1 tick of
        //  walk (0.22-0.28 m) ahead. Needs WFLib predict(..., drawnFrom): render offset drawn muzzle - at, eased out
        //  over the first tick. Shifting `at` instead moves the flight off the server's line (strafe: lateral).
        for (int k = 0; k < (keyed ? rd.pellets() : 1); k++) {
            Vec3 dir = keyed ? FireMath.pellet(z.dir(), cone, rd.patternDeg(), seed, k) : z.dir();
            ClientRounds.predict(rd.id(), p.getId(), shotSeq, at, dir.scale(speed).add(carrier),
                    rttTicks + ADOPT_SLACK_TICKS);
        }
        BarrelProbe.shot(p, shotSeq, at, z.dir(), speed, preset,
                Vec3.directionFromRotation(p.getXRot() + off[1], p.getYRot() + off[0]));
    }

    /** Eye -> muzzle of the shot at offset {@code off} ({@link Zeroing#shotOrigin}). */
    private static Vec3 origin(LocalPlayer p, GunDef def, GunState s, Round rd, float[] off) {
        lead(LEAD);
        return Zeroing.shotOrigin(ViewmodelRenderer.shotOrigin(p, def, s, ads, sprint, off, LEAD, ORIGIN), def, s, rd,
                Vec3.directionFromRotation(p.getXRot() + off[1], p.getYRot() + off[0]));
    }

    /**
     * Launch direction of the next round along {@code aim} from {@code o} (eye -> muzzle, world; null => the sight's
     * bore offset) ({@link Zeroing#sighted}); none or guided (launched along the aim) => {@code aim}.
     */
    public static Vec3 zeroed(GunDef def, GunState s, Vec3 aim, @Nullable Vec3 o) {
        Underbarrel.Armed a = Underbarrel.armed(def, s);
        nextRound(a.def(), a.state());
        KineticPreset preset = zeroRound == null ? null : KineticPresets.get(zeroRound.id());
        if (preset == null || a.def().guided() != null) {
            return aim;
        }
        double speed = launchSpeed(a.def(), a.state(), zeroRound, preset);
        SightGeometry geometry = SightGeometry.active(def, s);
        sightFlex(geometry.selection(), now(0), SIGHT_FLEX);
        return (o == null ? Zeroing.sighted(geometry, preset, aim, speed, SIGHT_FLEX[0], SIGHT_FLEX[1])
                : Zeroing.sighted(geometry, preset, aim, speed, o, SIGHT_FLEX[0], SIGHT_FLEX[1])).dir();
    }

    private static void nextRound(GunDef def, GunState s) {
        if (s != zeroState) {
            zeroState = s;
            GunLogic.Shot sh = GunLogic.consume(def, s);
            zeroRound = sh == null ? null : Round.of(sh.round());
        }
    }

    /** Rockets: preset speed ({@code RocketEntity.fire}). */
    private static double launchSpeed(GunDef def, GunState s, Round rd, KineticPreset preset) {
        return rd.motor() != null ? preset.muzzleSpeed() : BarrelVelocity.muzzleSpeed(preset, rd, def, s);
    }

    /** {@code round} null (cook-off) => the reference shot. */
    private static void recoilShot(GunDef def, GunState s, @Nullable Round round, float now, Posture posture) {
        GunDef.Recoil r = def.recoil();
        LocalPlayer p = Minecraft.getInstance().player;
        boolean moving = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) > ServerFire.MOVING;
        boolean busy = !p.getOffhandItem().isEmpty();
        float brace = Recoil.brace(r, posture, aim.rest);
        float scale = Recoil.shotScale(r, aim.rest, aim.fatigue, recoil.gap(now), air())
                * Recoil.gripScale(r, moving, busy) * (float) Exo.recoilMul(p)
                * (round == null ? 1 : RecoilPhysics.shotFactor(def, s, round, KineticPresets.get(round.id()),
                Stats.eval(s, Stat.VELOCITY, def.velocityFactor())));
        recoil.shot(r.profile(), seed, now,
                Recoil.pitchFactor(r, ads, posture, aim.rest) * Stats.eval(s, Stat.RECOIL_PITCH, 1) * scale,
                Recoil.yawFactor(r, ads, posture, aim.rest) * Stats.eval(s, Stat.RECOIL_YAW, 1) * scale,
                Recoil.visualGain(brace, posture), r.visual().roll().jitter(),
                Recoil.gripStretch(r, moving, busy, posture, aim.rest));
        punch = 1 - brace;
    }

    /**
     * One predicted round ({@code round}) of weapon {@code def} left {@code sub} ticks after this tick; underbarrel =>
     * its fire clip, on the host too while its motions are armed (ends the host's running action).
     */
    private static void shot(GunDef def, GunState s, Round round, boolean last, float sub, boolean under,
                             float cycleS) {
        float now = now(sub);
        Posture posture = AhfStance.posture(Minecraft.getInstance().player);
        recoilShot(def, s, round, now, posture);
        GunAction shot = GunAnimator.shotAction(last, ads > 0.5F);
        (under ? underAnim : anim).play(shot, now, cycleS);
        if (under && anim.underMotions()) {
            anim.play(shot, now, cycleS);
        }
        GunFx.shotAt(Minecraft.getInstance().player, def, s, round.casing(), last, now, round);
    }

    /** Sounds ({@code def}'s) + third-person clip of the action {@link #anim} just queued. */
    /** Running action's cues => replaced: an interruptible inspect's pending sounds die with it. */
    private static void cues(LocalPlayer p, GunDef def) {
        GunFx.cancel(p);
        anim.steps((a, off) -> GunFx.action(p, def, a, off));
    }

    /**
     * Shots due in {@code [clock, clock + 1)} at the fractional rpm accumulator: SEMI one per press, BURST
     * {@code burst} per press, AUTO while held. One {@link FireShot} per tick.
     */
    private static void fire(Minecraft mc, LocalPlayer p, ItemStack stack, GunDef def, boolean allowed) {
        boolean trigger = allowed && mc.options.keyAttack.isDown() && mc.screen == null;
        triggerHeld = trigger;
        boolean press = trigger && !triggerWas;
        triggerWas = trigger;
        GunState host = state(stack);
        Underbarrel.Armed armed = Underbarrel.armed(def, host);
        GunDef w = armed.def();
        GunState s = armed.state();
        if (press) {
            burstLeft = s.mode() == GunDef.FireMode.BURST ? w.burst() : 1;
            misfired = false;
        }
        boolean auto = s.mode() == GunDef.FireMode.AUTO;
        if (!trigger || !auto && burstLeft == 0 || misfired || nextShot < clock) {
            nextShot = Math.max(nextShot, clock);
        }
        if (!trigger || !auto && burstLeft == 0 || misfired) {
            return;
        }
        if (p.isSprinting()) {
            p.setSprinting(false);
            return;
        }
        boolean moving = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) > ServerFire.MOVING;
        SHOTS.clear();
        while (nextShot < clock + 1 && (auto || burstLeft > 0) && SHOTS.size() < FireShot.MAX_SHOTS) {
            long shotSeed = FireMath.shotSeed(spreadKey, roll + SHOTS.size());
            GunLogic.Shot sh = GunLogic.fire(w, s, mc.level.getGameTime(), shotSeed, Durability.client());
            if (sh == null) {
                SoundSpec dry = s.bolt() == Bolt.JAMMED && w.sounds().containsKey("jam") ? w.sounds().get("jam")
                        : w.sounds().get("dryFire");
                if (press && SHOTS.isEmpty() && dry != null) {
                    GunFx.play(p, dry);
                }
                burstLeft = 0;
                break;
            }
            float sub = Math.min((float) (nextShot - clock), 0x1.fffffep-1F);
            offsetAt(clock + (double) sub, ads, tmp2);
            ViewmodelRenderer.turnLag(tmp2);
            SightGeometry geometry = SightGeometry.active(def, host);
            sightFlex(geometry.selection(), now(sub), SIGHT_FLEX);
            Round round = Round.of(sh.round());
            Vec3 o = origin(p, def, host, round, tmp2);
            float cone = ServerFire.spread(w, s, AhfStance.posture(p), ads, moving, air(), mc.level.getGameTime(),
                    Durability.client()) * round.coneMul();
            if (sh.misfire()) {
                // Sent: the server rolls the same seed (MISFIRE ack), both rolls move on.
                SoundSpec click = w.sounds().get("dryFire");
                if (click != null) {
                    GunFx.play(p, click);
                }
                SHOTS.add(new FireShot.Shot(sub, tmp2[0], tmp2[1], (float) o.x, (float) o.y, (float) o.z,
                        SIGHT_FLEX[0], SIGHT_FLEX[1], cone));
                burstLeft = 0;
                misfired = true;
                break;
            }
            predict(p, s, w, geometry, round, seq + SHOTS.size(), shotSeed, tmp2, o, SIGHT_FLEX[0], SIGHT_FLEX[1], cone);
            SHOTS.add(new FireShot.Shot(sub, tmp2[0], tmp2[1], (float) o.x, (float) o.y, (float) o.z,
                    SIGHT_FLEX[0], SIGHT_FLEX[1], cone));
            LAST_SHOT[0] = tmp2[0];
            LAST_SHOT[1] = tmp2[1];
            s = sh.after();
            double at = clock + (double) sub;
            string = CycleRate.string(w, s, lastShotAt, at, string);
            lastShotAt = at;
            double interval = CycleRate.interval(w, s, shotSeed, string);
            shot(w, s, round, GunLogic.roundsLeft(w, s) == 0, sub, armed.under(), (float) interval / 20);
            nextShot += interval;
            if (!auto) {
                burstLeft--;
            }
        }
        if (SHOTS.isEmpty()) {
            return;
        }
        pred = armed.put(host, s);
        PacketDistributor.sendToServer(new FireShot(seq, clock,
                mc.level.getGameTime() - AhfConfig.lagCompInterpTicks(), List.copyOf(SHOTS)));
        int k = packets++ & (SENT_SEQ.length - 1);
        SENT_SEQ[k] = seq;
        SENT_TICK[k] = ticksTotal;
        seq += SHOTS.size();
        roll += SHOTS.size();
        unacked += SHOTS.size();
    }

    public static void onAck(ShotAck.Batch b) {
        int last = b.acks().getLast().seq();
        for (int i = 1; i <= Math.min(packets, SENT_SEQ.length); i++) {
            int k = (packets - i) & (SENT_SEQ.length - 1);
            if (SENT_SEQ[k] <= last) {
                rttTicks = Math.min(ticksTotal - SENT_TICK[k], MAX_RTT_TICKS);
                break;
            }
        }
        for (ShotAck a : b.acks()) {
            if (!a.accepted()) {
                rejected++;
            }
        }
        unacked = Math.max(unacked - b.acks().size(), 0);
        roll = b.rolls() + unacked;
        pred = unacked == 0 || held == null ? null : replay(Minecraft.getInstance().player.getMainHandItem());
    }

    /** Stack state (server's, synced before this tick's acks) with the still-unacked shots replayed (same seeds): the cycle rate reads the temperature. */
    @Nullable
    private static GunState replay(ItemStack stack) {
        if (stack.getItem() != held) {
            return null;
        }
        GunState s = Guns.state(stack);
        long now = Minecraft.getInstance().level.getGameTime();
        boolean on = Durability.client();
        for (int i = 0; i < unacked; i++) {
            Underbarrel.Armed a = Underbarrel.armed(held.def(), s);
            GunLogic.Shot sh = GunLogic.fire(a.def(), a.state(), now, FireMath.shotSeed(spreadKey, roll - unacked + i), on);
            if (sh == null) {
                break;
            }
            s = a.put(s, sh.after());
        }
        return s;
    }

    /** Server-started step on the held gun (co-op belt link): clip + its cues now. */
    public static void ownAction(GunAction a) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (held != null && anim != null && p != null) {
            anim.play(a, now(0));
            cues(p, held.def());
        }
    }

    /** Server cook-off of the held gun: nothing predicted => recoil + shot clip + local FX now. */
    public static void cookOff(Casing casing) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (held == null || anim == null || p == null) {
            return;
        }
        GunState s = Guns.state(p.getMainHandItem());
        boolean last = GunLogic.roundsLeft(held.def(), s) == 0;
        float now = now(0);
        Posture posture = AhfStance.posture(p);
        recoilShot(held.def(), s, null, now, posture);
        anim.play(GunAnimator.shotAction(last, ads > 0.5F), now);
        GunFx.shot(p, held.def(), s, casing, last, true, null);
    }

    /** Server refused a timed action the client already animates. */
    public static void onActionResult(GunActionResult r) {
        if (!r.ok() && anim != null) {
            anim.cancel(now(0));
            if (underAnim != null) {
                underAnim.cancel(now(0));
            }
            GunFx.cancel(Minecraft.getInstance().player);
        }
    }

    public static void onTune(TuneResult r) {
        SightControl.onResult(r);
        AttachScreen.onResult(r);
    }

    static void onServerRules(ServerRulesEvent rules) {
        breathHoldLimitTicks = rules.breathHoldLimitTicks();
        breathHoldOverrunCooldownTicks = rules.breathHoldOverrunCooldownTicks();
        breathHoldMinStamina = rules.breathHoldMinStamina();
        autoCycle = rules.autoCycle();
        Durability.client(rules.durability());
    }

    public static void onSpreadKey(SpreadKey k) {
        spreadKey = k.key();
        keyed = true;
    }

    public static void onBreathHoldState(BreathHoldState state) {
        boolean wasHeld = breathHeld;
        breathHeld = state.active();
        if (wasHeld != breathHeld) BREATH_SWAY.held(breathHeld, clock);
        breathReleaseRequired = state.releaseRequired();
        breathRequestSent = state.active() || state.releaseRequired();
        breathHoldEndsAt = clock + state.holdRemainingTicks();
        breathCooldownUntil = clock + state.cooldownRemainingTicks();
    }

    private static void updateBreathHold(boolean eligible) {
        boolean down = GunKeys.BREATH_HOLD.isDown();
        boolean pressed = down && !breathKeyDown;
        boolean released = !down && breathKeyDown;
        breathKeyDown = down;
        if (released) {
            PacketDistributor.sendToServer(new BreathHoldCommand(false));
            breathRequestSent = false;
            if (breathHeld) BREATH_SWAY.held(false, clock);
            breathHeld = false;
            breathReleaseRequired = false;
            return;
        }
        if (pressed && eligible && !breathHeld && !breathReleaseRequired
                && clock >= breathCooldownUntil
                && (!WEIGHT || aim.staminaFraction >= breathHoldMinStamina)) {
            breathHeld = true;
            BREATH_SWAY.held(true, clock);
            breathHoldEndsAt = clock + breathHoldLimitTicks;
            aim.breathSwayScale = BREATH_SWAY.scale(clock);
            PacketDistributor.sendToServer(new BreathHoldCommand(true));
            breathRequestSent = true;
        }
        if (breathHeld && (!eligible || WEIGHT && aim.staminaFraction < breathHoldMinStamina
                || clock >= breathHoldEndsAt)) {
            BREATH_SWAY.held(false, clock);
            breathHeld = false;
            breathReleaseRequired = true;
            if (clock >= breathHoldEndsAt) breathCooldownUntil = clock + breathHoldOverrunCooldownTicks;
        }
    }

    private static void releaseBreathHold() {
        if (breathRequestSent || breathHeld || breathReleaseRequired) {
            PacketDistributor.sendToServer(new BreathHoldCommand(false));
        }
        if (breathHeld) BREATH_SWAY.held(false, clock);
        breathRequestSent = false;
        breathHeld = false;
        breathReleaseRequired = false;
        breathKeyDown = GunKeys.BREATH_HOLD.isDown();
    }

    static void reset() {
        SightControl.reset();
        held = null;
        anim = null;
        slot = -1;
        adsTarget = false;
        rmb.off();
        holstered = null;
        releaseAfterSwitch = false;
        ads = adsO = hold = holdO = sprint = sprintO = sprintOO = bipod = bipodO = 0;
        modeFrom = modeTo = null;
        fireDef = null;
        under = false;
        underAt = -1;
        underUntil = 0;
        underAnim = null;
        deadzone[0] = deadzone[1] = 0;
        recoil.reset();
        hudUntil = -1;
        clock = 0;
        seq = 0;
        roll = 0;
        keyed = false;
        unacked = 0;
        pred = null;
        nextShot = 0;
        triggerWas = false;
        triggerHeld = false;
        breathKeyDown = false;
        breathRequestSent = false;
        breathHeld = false;
        breathReleaseRequired = false;
        breathHoldEndsAt = breathCooldownUntil = 0;
        BREATH_SWAY.reset();
        WALK_SWAY.reset();
        ViewmodelRenderer.resetTurnInertia();
        packets = 0;
    }

    static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            reset();
            return;
        }
        if (mc.isPaused()) {
            GunKeys.drain();
            return;
        }
        ticks++;
        clock++;
        ticksTotal++;
        ItemStack stack = p.getMainHandItem();
        GunItem g = stack.getItem() instanceof GunItem gi ? gi : null;
        int sel = p.getInventory().selected;
        if (releaseAfterSwitch && !mc.options.keyUse.isDown() && !mc.options.keyAttack.isDown()) {
            releaseAfterSwitch = false;
        }
        if (holstered != null && g == held && sel == slot) {
            holstered = null;
            anim.cancel(ticks / 20F);
        } else if (holstered == null && held != null && (g != held || sel != slot) && takedown(p)) {
            releaseBreathHold();
            GunKeys.drain();
            return;
        }
        if (holstered != null) {
            if (ticks / 20F < holsterUntil) {
                releaseBreathHold();
                GunKeys.drain();
                adsO = ads;
                ads = approach(ads, 0, AdsRamp.step(held.def(), state(holstered), aim.load, aim.fatigue));
                holdO = hold;
                hold = approach(hold, 0, AimInput.HOLD_STEP);
                return;
            }
            holstered = null;
        }
        if (g != held || sel != slot) {
            equip(p, g, stack, sel);
        }
        if (held == null) {
            releaseBreathHold();
            if (stack.getItem() instanceof Magazine && mc.screen == null && GunKeys.LOAD_PRESET.consumeClick()) {
                mc.setScreen(new LoadPresetScreen());
            }
            GunKeys.drain();
            return;
        }
        float now = ticks / 20F;
        GunDef def = held.def();
        GunState s = state(stack);
        fireDef = Underbarrel.armed(def, s).def();
        underAnimFor(def, s, now);
        boolean u = Underbarrel.selected(s) != null;
        if (u != under) {
            under = u;
            underAt = now;
            recoil.reset();
            nextShot = Math.max(nextShot, clock);
            // third person: GunMotionTrack switches on the synced state
            if (!u && anim.underMotions()) {
                anim.play(GunAction.SWITCH_OUT, now);
            }
            anim.under(u ? fireDef : null, now);
            if (u && anim.underMotions()) {
                anim.play(GunAction.SWITCH_IN, now);
            }
            GunDef weapon = Underbarrel.weapon(s);
            if (weapon != null) {
                GunFx.action(p, weapon, u ? GunAction.SWITCH_IN : GunAction.SWITCH_OUT, 0);
            }
        }
        if (underUntil != 0 && (s.under() == underTo || now > underUntil)) {
            underUntil = 0;
        }
        boolean blocked = Gates.blocked(p);
        keys(p, def, s, blocked, now);
        GunAction act = anim.action(now);
        if (act != null && GunAnimator.reloading(act)) {
            hudUntil = Math.max(hudUntil, now + HUD_SHOW_S);
        }
        if (swapUntil >= 0) {
            boolean reloading = act != null && GunAnimator.reloading(act);
            if (!Objects.equals(s.mag().orElse(null), swapFrom) || !reloading && now > swapUntil) {
                swapUntil = -1;
            } else if (reloading) {
                swapUntil = now + (rttTicks + ADOPT_SLACK_TICKS) / 20F;
            }
        }

        if (blocked) {
            rmb.off();
        } else if (mc.screen != null) {
            rmb.cancel();
        } else {
            rmb.tick(mc.options.keyUse.isDown(), ticks);
        }
        boolean target = rmb.ads && !blocked && !Gates.adsRefused(p, def, s) && (act == null || GunAnimator.firing(act)
                || act == GunAction.CYCLE || act == GunAction.MODE_SWITCH);
        if (rmb.ads && p.isSprinting()) {
            p.setSprinting(false);
        }
        requestAds(p, target);
        GunSoundEvents.localAds(p, def, target);
        holdO = hold;
        hold = approach(hold, rmb.hold ? 1 : 0, AimInput.HOLD_STEP);

        readAim(p);
        updateBreathHold(g != null && g == held && sel == slot && !blocked && mc.screen == null);
        adsO = ads;
        ads = approach(ads, target ? 1 : 0, AdsRamp.step(def, s, aim.load, aim.fatigue));
        groundEdge(p);
        WALK_SWAY.tick(p.walkDistO, p.walkDist, clock, (p.walkDist - p.walkDistO) / 0.6F, (float) ServerFire.MOVING,
                p.onGround() ? ads * Sway.stanceFactor(aim) : 0, seed);
        sprintOO = sprintO;
        sprintO = sprint;
        sprint = approach(sprint, p.isSprinting() ? 1 : 0, SPRINT_RATE);
        strideO = stride;
        if (p.isSprinting() && p.onGround()) {
            stride += (p.walkDist - p.walkDistO) / 0.6F;
        }
        SightControl.tick(def, Guns.state(stack), state(stack), now);
        act = anim.action(now);
        float sprinted = ViewmodelMath.ease(Math.max(sprint, Math.max(sprintO, sprintOO)));
        fire(mc, p, stack, def, !blocked && underUntil == 0 && !ViewmodelRenderer.blocked(sprinted, ViewmodelMath.ease(Math.min(ads, adsO)))
                && FireGates.allow(def) && (act == null || GunAnimator.firing(act)
                || act == GunAction.INSPECT || act == GunAction.INSPECT_EMPTY || act == GunAction.INSPECT_UNLOADED
                || act == GunAction.INSPECT_UNLOADED_EMPTY || act == GunAction.BELT_LINK));
        s = state(stack);
        boolean empty = !GunLogic.tactical(def, s);
        bipodO = bipod;
        bipod = approach(bipod, aim.rest == Rest.BIPOD ? 1 : 0, Bipods.step(def, s));
        if (modeTo != null && (s.mode() != modeFrom || now > modeUntil)) {
            modeFrom = modeTo = null;
        }
        selectorO = selector;
        selector = approach(selector, def.fireModes().indexOf(modeTo != null ? modeTo : s.mode()),
                GunAnimator.selectorStep(def));
        anim.base(anim.baseFor(ads, empty), now);
        anim.hints(ads);
        anim.stride(stride);
    }

    /** Takeoff / landing => {@link WalkSway#impact}; landing strength from the last airborne fall speed. */
    private static void groundEdge(LocalPlayer p) {
        boolean ground = p.onGround();
        if (ground != wasOnGround) {
            landAge = 0;
            if (ground) {
                WALK_SWAY.impact(clock, fallSpeed / WalkSway.FULL_FALL, false, seed);
            } else if (p.getDeltaMovement().y > 0) {
                WALK_SWAY.impact(clock, 1, true, seed);
            }
            wasOnGround = ground;
        } else {
            landAge = Math.min(landAge + 1, WalkSway.LAND_TICKS);
        }
        fallSpeed = ground ? 0 : (float) Math.max(fallSpeed, -p.getDeltaMovement().y);
    }

    /** Frame start: recoil camera per frame (view rotation is not tick-lerped => a tick step would saw-tooth the sight). */
    static void onFrame(RenderFrameEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || held == null || mc.isPaused()) {
            return;
        }
        frameNow = now(e.getPartialTick().getGameTimeDeltaPartialTick(false));
        recoil.step(fireDef.recoil().profile(), frameNow, tmp);
        if (tmp[0] != 0 || tmp[1] != 0) {
            float x = Mth.clamp(p.getXRot() + tmp[1], -90, 90);
            p.xRotO += x - p.getXRot();
            p.yRotO += tmp[0];
            p.setXRot(x);
            p.setYRot(p.getYRot() + tmp[0]);
        }
    }

    /**
     * Hotbar left the held gun: its takedown clip (authored only) plays on a snapshot of it before the new item is
     * equipped. Server state moved on already; the new gun is drawn only after (client-conservative).
     */
    private static boolean takedown(LocalPlayer p) {
        ItemStack old = p.getInventory().getItem(slot);
        if (old.getItem() != held) {
            return false;
        }
        boolean empty = !GunLogic.tactical(held.def(), state(old));
        float d = anim.takedown(empty);
        if (d <= 0) {
            return false;
        }
        if (adsTarget) {
            requestAds(p, false);
        }
        rmb.off();
        float now = ticks / 20F;
        anim.play(empty ? GunAction.TAKEDOWN_EMPTY : GunAction.TAKEDOWN, now);
        cues(p, held.def());
        holstered = old.copy();
        holsterUntil = now + d;
        releaseAfterSwitch = true;
        return true;
    }

    /** Equip resets the clock, timers and shot index (server recompute follows the same rule). */
    private static void equip(LocalPlayer p, @Nullable GunItem g, ItemStack stack, int sel) {
        releaseBreathHold();
        if (adsTarget) {
            requestAds(p, false);
        }
        GunFx.cancel(p);
        SoundSpec holster = held == null ? null : held.def().sounds().get("holster");
        if (holster != null) {
            GunFx.play(p, holster);
        }
        float shift = (ticks - 1) / 20F;
        hudUntil -= shift;
        ticks = 1;
        held = g;
        slot = sel;
        swapUntil = -1;
        ads = adsO = hold = holdO = bipod = bipodO = 0;
        modeFrom = modeTo = null;
        cycleUntil = 0;
        rmb.off();
        deadzone[0] = deadzone[1] = 0;
        ViewmodelRenderer.resetTurnInertia();
        recoil.reset();
        WALK_SWAY.reset();
        pred = null;
        triggerWas = true;
        burstLeft = 0;
        misfired = false;
        seed = Seeded.playerSeed(p.getUUID());
        SightControl.reset();
        if (g == null) {
            anim = null;
            return;
        }
        fireDef = Underbarrel.armed(g.def(), Guns.state(stack)).def();
        under = Underbarrel.selected(Guns.state(stack)) != null;
        underUntil = 0;
        underAnim = null;
        selector = selectorO = Math.max(0, g.def().fireModes().indexOf(Guns.state(stack).mode()));
        anim = new GunAnimator(g.def());
        anim.under(fireDef == g.def() ? null : fireDef, now(0));
        anim.equip(!GunLogic.tactical(g.def(), Guns.state(stack)), now(0));
        cues(p, held.def());
    }

    private static void keys(LocalPlayer p, GunDef def, GunState s, boolean blocked, float now) {
        while (GunKeys.MAG_CHECK.consumeClick()) {
            hudUntil = now + HUD_SHOW_S;
        }
        while (GunKeys.ZOOM.consumeClick()) {
            PipScope.cycle(1);
        }
        GunAction act = anim.action(now);
        boolean free = !blocked && (act == null || GunAnimator.firing(act)
                || act == GunAction.INSPECT || act == GunAction.INSPECT_EMPTY || act == GunAction.INSPECT_UNLOADED
                || act == GunAction.INSPECT_UNLOADED_EMPTY);
        Underbarrel.Armed armed = Underbarrel.armed(def, s);
        GunDef w = armed.def();
        GunState ws = armed.state();
        int wheel = MagSelect.takePick();
        if (wheel >= 0 && free && ws.bolt() != Bolt.JAMMED && reload(p.getInventory(), armed, now, wheel)) {
            cues(p, w);
            send(GunActions.Kind.RELOAD, wheel);
            free = false;
        }
        while (GunKeys.RELOAD.consumeClick()) {
            if (!blocked && (act == GunAction.LOAD_START || act == GunAction.LOAD_LOOP)) {
                float end = (armed.under() ? underAnim : anim).stopLoad(now);
                if (end >= 0) {
                    if (armed.under()) {
                        anim.mirror(underAnim, now);
                    }
                    GunFx.cancelAfter(p, end);
                    GunFx.action(p, w, GunAction.LOAD_END, end);
                    send(GunActions.Kind.RELOAD);
                }
            } else if (free && ws.bolt() == Bolt.JAMMED) {
                if (armed.under()) {
                    underPlay(GunAction.UNJAM, now);
                } else {
                    anim.play(GunAction.UNJAM, now);
                }
                cues(p, w);
                send(GunActions.Kind.RELOAD);
                hudUntil = now + HUD_SHOW_S;
                free = false;
            } else if (free && MagSelect.choosable(p, armed)) {
                reloadPressed = now;
            } else if (free && reload(p.getInventory(), armed, now)) {
                cues(p, w);
                send(GunActions.Kind.RELOAD);
                free = false;
            }
        }
        if (reloadPressed >= 0) {
            boolean tap = !GunKeys.RELOAD.isDown();
            if (tap || now - reloadPressed >= MagSelect.HOLD_S) {
                reloadPressed = -1;
                if (free && tap && reload(p.getInventory(), armed, now)) {
                    cues(p, w);
                    send(GunActions.Kind.RELOAD);
                    free = false;
                } else if (free && !tap && MagSelect.open(p, armed)) {
                    free = false;
                }
            }
        }
        while (GunKeys.SERVICE.consumeClick()) {
            Service.Pick pick = free && !armed.under() && p.getOffhandItem().isEmpty()
                    ? Service.pick(def, s, p.getInventory().items) : null;
            if (pick != null) {
                anim.hold(GunAction.SERVICE, now, Service.ticks(def, pick.role()) / 20F);
                cues(p, def);
                send(GunActions.Kind.SERVICE);
                free = false;
            }
        }
        while (GunKeys.CLEAN.consumeClick()) {
            if (free && !armed.under() && p.getOffhandItem().isEmpty() && Cleaning.needed(def, s)
                    && Cleaning.kit(p.getInventory().items) >= 0) {
                anim.hold(GunAction.SERVICE, now, Cleaning.TICKS / 20F);
                cues(p, def);
                send(GunActions.Kind.CLEAN);
                free = false;
            }
        }
        while (GunKeys.BARREL.consumeClick()) {
            if (free && !armed.under() && def.maintenance().modularBarrel() && def.barrel().quickChange()
                    && GunActions.spare(p, def) != null) {
                anim.play(GunAction.BARREL_CHANGE, now);
                cues(p, def);
                send(GunActions.Kind.BARREL);
                hudUntil = now + HUD_SHOW_S;
                free = false;
            }
        }
        while (GunKeys.UNLOAD.consumeClick()) {
            if (free && w.disposable() == null
                    && !(GunLogic.internalFeed(w) ? ws.internal().isEmpty() : ws.mag().isEmpty())) {
                GunAction unloadAction = !GunLogic.internalFeed(w) && !GunActions.seatedBoxed(ws)
                        && ActionTimes.has(w, GunAction.BELT_REMOVE) ? GunAction.BELT_REMOVE : GunAction.UNLOAD;
                if (armed.under()) {
                    underPlay(unloadAction, now);
                } else {
                    anim.play(unloadAction, now);
                }
                cues(p, w);
                send(GunActions.Kind.UNLOAD);
                hudUntil = now + HUD_SHOW_S;
                free = false;
                unloadPending = !GunLogic.internalFeed(w);
            }
        }
        while (GunKeys.MODE.consumeClick()) {
            if (free && w.fireModes().size() > 1) {
                modeFrom = ws.mode();
                modeTo = GunLogic.nextMode(w, ws).mode();
                modeUntil = now + (ActionTimes.ticks(w, GunAction.MODE_SWITCH) + MAX_RTT_TICKS) / 20F;
                anim.play(GunAction.MODE_SWITCH, now);
                cues(p, w);
                send(GunActions.Kind.MODE);
                hudUntil = now + HUD_SHOW_S;
                free = false;
            }
        }
        if (cycleUntil != 0 && (ws.bolt() != Bolt.SPENT || now > cycleUntil)) {
            cycleUntil = 0;
        }
        boolean cycle = autoCycle && act == null && ws.bolt() == Bolt.SPENT && cycleUntil == 0;
        while (GunKeys.CYCLE.consumeClick()) {
            cycle = true;
        }
        if (cycle && free && w.action() == GunDef.Action.MANUAL) {
            if (armed.under()) {
                underPlay(GunAction.CYCLE, now);
            } else {
                anim.play(GunAction.CYCLE, now);
            }
            cues(p, w);
            send(GunActions.Kind.CYCLE);
            cycleUntil = now + (ActionTimes.ticks(w, GunAction.CYCLE) + MAX_RTT_TICKS) / 20F;
            free = false;
        }
        while (GunKeys.UNDERBARREL.consumeClick()) {
            if (free && underUntil == 0 && Underbarrel.path(s.attachments()) != null) {
                underTo = !s.under();
                underUntil = now + MAX_RTT_TICKS / 20F;
                PacketDistributor.sendToServer(new GunTune(GunTune.Op.UNDER, List.of(), underTo ? 1 : 0, 0));
                hudUntil = now + HUD_SHOW_S;
                free = false;
            }
        }
        while (GunKeys.SIGHT.consumeClick()) {
            if (ads > 0.5F) {
                SightControl.cycle(def, s);
                hudUntil = now + HUD_SHOW_S;
            }
        }
        while (GunKeys.ZERO_UP.consumeClick()) {
            SightControl.zero(def, s, 1);
            hudUntil = now + HUD_SHOW_S;
        }
        while (GunKeys.ZERO_DOWN.consumeClick()) {
            SightControl.zero(def, s, -1);
            hudUntil = now + HUD_SHOW_S;
        }
        while (GunKeys.MAGNIFIER.consumeClick()) {
            SightControl.magnifier(s, now);
        }
        while (GunKeys.SENSOR.consumeClick()) {
            SightControl.sensor(def, s, now);
        }
        while (GunKeys.RANGEFIND.consumeClick()) {
            RangeReadout.measure(def, s);
        }
        while (GunKeys.LIGHT.consumeClick()) {
            if (WeaponLight.combined(def, s)) {
                // Laser + light unit: laser -> flashlight -> both.
                WeaponLight.Mode next = WeaponLight.Mode.of(s).next();
                GunState to = next.apply(s);
                PacketDistributor.sendToServer(new GunTune(GunTune.Op.LIGHT, List.of(), to.light() ? 1 : 0,
                        to.laserOff() ? 1 : 0));
                p.displayClientMessage(Component.translatable(next.key()), true);
            } else {
                PacketDistributor.sendToServer(new GunTune(GunTune.Op.LIGHT, List.of(), s.light() ? 0 : 1, 0));
            }
        }
        while (GunKeys.ATTACHMENTS.consumeClick()) {
            if (free && act == null) {
                Minecraft.getInstance().setScreen(new AttachScreen());
            }
        }
        while (GunKeys.INSPECT.consumeClick()) {
            if (free && act == null && anim.underMotions()) {
                underPlay(GunLogic.roundsLeft(w, ws) > 0 ? GunAction.INSPECT : GunAction.INSPECT_EMPTY, now);
                cues(p, w);
                free = false;
            } else if (free && act == null) {
                boolean loaded = GunLogic.tactical(def, s);
                anim.play(def.feed() instanceof GunDef.Feed.Magazine && s.mag().isEmpty()
                        ? loaded ? GunAction.INSPECT_UNLOADED : GunAction.INSPECT_UNLOADED_EMPTY
                        : loaded ? GunAction.INSPECT : GunAction.INSPECT_EMPTY, now);
                cues(p, held.def());
                free = false;
            }
        }
    }

    /**
     * Predicts the server's choice in {@code GunActions.start} for the armed weapon; false => server would refuse.
     */
    static boolean reload(Inventory inv, Underbarrel.Armed armed, float now) {
        return reload(inv, armed, now, -1);
    }

    /** {@code magSlot}: as {@link GunActions#magazineSlot}. */
    static boolean reload(Inventory inv, Underbarrel.Armed armed, float now, int magSlot) {
        GunDef def = armed.def();
        GunState s = armed.state();
        if (def.disposable() != null) {
            return false;
        }
        if (def.feed() instanceof GunDef.Feed.Internal in) {
            int free = GunLogic.internalFree(def, s);
            int have = acceptedRounds(inv, def);
            if (free == 0 || have == 0) {
                return false;
            }
            boolean perRound = in.perRound() && (def.animations().containsKey(GunAction.LOAD_LOOP)
                    || !def.animations().containsKey(GunAction.LOAD_START));
            int loops = perRound ? Math.min(free, have) : 0;
            if (armed.under()) {
                underAnim.load(loops, now);
                anim.mirror(underAnim, now);
            } else {
                anim.load(loops, now);
            }
        } else {
            if (GunLogic.quick(def, s)) {
                anim.play(GunAction.RELOAD_QUICK, now);
                hudUntil = now + HUD_SHOW_S;
                return true;
            }
            int slot = GunActions.magazineSlot(inv, def, s, magSlot);
            if (slot < 0) {
                return false;
            }
            ItemStack st = inv.items.get(slot);
            incoming = new MagDraw.Incoming(Guns.magRef(st).def(), MagFill.contents(st).total());
            unloadPending = false;
            // underbarrel magazine never shows at the host's MAG_SOCKET
            swapUntil = armed.under() ? -1 : now;
            swapFrom = s.mag().orElse(null);
            anim.sequence(GunActions.magazineSteps(def, s, incoming.rounds(), GunActions.seatedBoxed(s),
                    incoming.def().display().model() != null), now);
        }
        hudUntil = now + HUD_SHOW_S;
        return true;
    }

    static int acceptedRounds(Inventory inv, GunDef def) {
        int n = 0;
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack st = i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
            AmmoVariant v = AmmoItems.variantOf(st);
            if (v != null && GunLogic.acceptsRound(def, v)) {
                n += st.getCount();
            }
        }
        return n;
    }

    private static void send(GunActions.Kind k) {
        send(k, -1);
    }

    private static void send(GunActions.Kind k, int magSlot) {
        PacketDistributor.sendToServer(new GunCommand(k, magSlot));
    }

    private static void requestAds(LocalPlayer p, boolean target) {
        if (target == adsTarget) {
            return;
        }
        adsTarget = target;
        StanceState cur = AhfStance.get(p);
        StanceClient.request(cur == null ? StanceRequest.STAND.withAds(target, 0, 0)
                : StanceRequest.of(cur).withAds(target, cur.aimYaw(), cur.aimPitch()));
    }

    private static void readAim(LocalPlayer p) {
        aim.posture = AhfStance.posture(p);
        aim.crouching = p.isCrouching();
        StanceState st = AhfStance.get(p);
        aim.rest = st == null ? Rest.NONE : st.rest();
        if (WEIGHT) {
            WeightClient.read(aim);
        }
        aim.pain = PainSway.intensity(p, false);
        aim.painAmpDeg = PainSway.amplitudeDeg();
        aim.exoSway = (float) Exo.swayMul(p);
    }

    private static float approach(float from, float to, float step) {
        return from < to ? Math.min(from + step, to) : Math.max(from - step, to);
    }

    /** Mouse turn with a gun: zoom-scaled, through the deadzone; seated bipod => swing about it. */
    public static void turn(LocalPlayer p, double yRot, double xRot, Operation<Void> op) {
        if (held == null) {
            op.call(p, yRot, xRot);
            return;
        }
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        float z = ScopeMath.turnZoom(zoom(pt), PipScope.magnification(), ViewmodelMath.ease(ads(pt)),
                PipScope.shown());
        float r = Deadzone.radius(ClientConfig.DEADZONE.get().floatValue(),
                ServerConfig.DEADZONE_CAP.get().floatValue());
        float dYaw = (float) yRot * TURN_DEG / z;
        float dPitch = (float) xRot * TURN_DEG / z;
        // The inertial layer samples the full zoom-scaled input independently of Deadzone's camera split.
        ViewmodelRenderer.turnInput(dYaw, dPitch, System.nanoTime());
        // No deadzone on a seated bipod: a held offset folds into the camera.
        if (SeatedSwing.HOOK.get().swing(p, p.getYRot() + deadzone[0] + dYaw, p.getXRot() + deadzone[1] + dPitch)) {
            deadzone[0] = deadzone[1] = 0;
            return;
        }
        Deadzone.move(deadzone, dYaw, dPitch, r, cam);
        op.call(p, (double) (cam[0] / TURN_DEG), (double) (cam[1] / TURN_DEG));
    }

    /**
     * Use / attack never reach vanilla with a gun, while a takedown plays or is due (hotbar left the gun this tick,
     * {@link #onTick} not yet run), or until both keys are released after one.
     */
    static void onInteract(InputEvent.InteractionKeyMappingTriggered e) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null && (e.isUseItem() || e.isAttack()) && (p.getMainHandItem().getItem() instanceof GunItem
                || holstered != null || releaseAfterSwitch
                || held != null && (p.getMainHandItem().getItem() != held || p.getInventory().selected != slot))) {
            e.setCanceled(true);
            e.setSwingHand(false);
        }
    }
}
