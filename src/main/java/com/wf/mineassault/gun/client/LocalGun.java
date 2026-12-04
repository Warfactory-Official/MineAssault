package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wf.ahf.client.StanceClient;
import com.wf.ahf.config.AhfConfig;
import com.wf.ahf.stance.AhfStance;
import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.ahf.stance.StanceRequest;
import com.wf.ahf.stance.StanceState;
import com.wf.mineassault.aim.AdsRamp;
import com.wf.mineassault.aim.AimState;
import com.wf.mineassault.aim.Deadzone;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.aim.RecoilPhysics;
import com.wf.mineassault.aim.Smoothed;
import com.wf.mineassault.aim.Sway;
import com.wf.mineassault.aim.WalkSway;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.aim.client.WeightClient;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.attach.Bipods;
import com.wf.mineassault.attach.SightGeometry;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.client.AttachScreen;
import com.wf.mineassault.attach.client.LoadPresetScreen;
import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.SightDynamics;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.fx.client.GunSoundEvents;
import com.wf.mineassault.gun.BarrelVelocity;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Cleaning;
import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.gun.Service;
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
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.gun.MagIncoming;
import com.wf.mineassault.view.debug.ViewObservers;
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

import java.util.List;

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
    private static final ShotPrediction shots = new ShotPrediction();
    private static final ShotScheduler scheduler = new ShotScheduler();
    private static boolean triggerHeld;
    private static final BreathHoldClient breath = new BreathHoldClient(
            hold -> PacketDistributor.sendToServer(new BreathHoldCommand(hold)), WEIGHT);
    private static final WalkSway WALK_SWAY = new WalkSway();
    private static boolean wasOnGround = true;
    private static int landAge = WalkSway.LAND_TICKS;
    private static float fallSpeed;
    /** Server {@code cycleAction} AUTOMATIC: spent manual action cycles once the fire clip ends. */
    private static boolean autoCycle = true;
    private static int slot = -1;
    @Nullable
    private static GunItem held;
    @Nullable
    private static GunAnimator anim;
    private static final AimInput rmb = new AimInput();
    private static boolean adsTarget;
    private static final Smoothed ads = new Smoothed();
    private static final Smoothed hold = new Smoothed();
    /** {@code oo}: the frame before a shot's tick lerps it (barrel off the aim there too). */
    private static final Smoothed sprint = new Smoothed();
    /** Horizontal blocks moved sprinting on ground ({@link GunDef.Sprint#move} clock). */
    private static final Smoothed stride = new Smoothed();
    /** Bipod deploy progress (clip scrub): up while rest is BIPOD, down while stowing. */
    private static final Smoothed bipod = new Smoothed();
    /** Selector position, fire-mode index (fractional while moving) -> {@code selector} layer. */
    private static final Smoothed selector = new Smoothed();
    private static final KeyLogic keyLogic = new KeyLogic();
    private static final float[] deadzone = new float[2];
    private static final float[] cam = new float[2];
    private static final float[] tmp = new float[2];
    private static final float[] tmp2 = new float[2];
    private static final AimState aim = new AimState();
    private static ViewPort view;
    public static void bind(ViewPort port) {
        view = port;
    }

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
    /** Selected underbarrel's own clips (its attachment model); null => host armed. */
    @Nullable
    private static GunAnimator underAnim;
    private static long seed;
    /** Seconds at the start of the current frame ({@link #onFrame}). */
    private static float frameNow;
    private static int ticksTotal;
    private static float hudUntil = -1;
    /** Magazine the last predicted swap seats; read while a reload clip plays. */
    @Nullable
    private static MagIncoming incoming;
    private static final MagSwapPrediction magSwap = new MagSwapPrediction();
    /** Takedown clip of the gun being put away (hotbar changed): its snapshot is drawn until the clip ends, then equip. */
    private static final Holster<ItemStack> holster = new Holster<>();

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
    public static MagIncoming incoming() {
        return incoming;
    }

    public static boolean unloadPending() {
        return magSwap.unloadPending();
    }

    public static boolean swapPending() {
        return magSwap.swapPending();
    }

    public static float now(float partialTick) {
        return (ticks + partialTick) / 20F;
    }

    /** Linear ADS progress at {@code pt}; sway + recoil take this, viewmodel + zoom ease it. */
    public static float ads(float pt) {
        return ads.lerp(pt);
    }

    public static float sprint(float pt) {
        return sprint.lerp(pt);
    }

    public static float stride(float pt) {
        return stride.lerp(pt);
    }

    public static float bipod(float pt) {
        return bipod.lerp(pt);
    }

    public static float selector(float pt) {
        return selector.lerp(pt);
    }

    /** The local player's gun at {@code pt}; null => none held. */
    @Nullable
    public static GunFrame frame(float pt, LocalPlayer p) {
        if (held == null) {
            return null;
        }
        ItemStack stack = holster.stack() != null ? holster.stack() : equipped(p);
        float now = now(pt);
        float[] offset = new float[2];
        float[] lead = new float[2];
        offset(Minecraft.getInstance(), pt, offset);
        lead(lead);
        return new GunFrame(held, stack, state(stack), anim, underAnim, underHold(now), now, ads.lerp(pt),
                sprint.lerp(pt), stride.lerp(pt), bipod.lerp(pt), selector.lerp(pt), triggerHeld, incoming,
                magSwap.unloadPending(), magSwap.swapPending(), stanceFactor(), kick(pt, new Vector3f()), kickRoll(pt),
                walkShift(pt, new Vector3f()), offset, lead);
    }

    /** Stack in the slot {@link #held} was equipped from (hotbar may have moved since the last tick). */
    public static ItemStack equipped(LocalPlayer p) {
        return slot < 0 ? ItemStack.EMPTY : p.getInventory().getItem(slot);
    }

    /** Gun stack still drawn while its takedown plays (main hand already changed); null otherwise. */
    @Nullable
    public static ItemStack holstered() {
        return holster.stack();
    }

    /**
     * Current world zoom (FOV divisor): active sight's (blended while switching) x {@link #refZoom} eased by ADS; x RMB
     * hold zoom.
     */
    public static float zoom(float pt) {
        return ScopeMath.worldDivisor(SightControl.zoom(now(pt)), refZoom(), Smoothed.ease(ads(pt)),
                AimInput.zoom(Smoothed.ease(hold.lerp(pt))));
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
        return held == null || rmb.sprintAllowed(ads.v());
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
        GunState s = shots.pred() != null && stack.getItem() == held ? shots.pred() : Guns.state(stack);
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
                : Smoothed.ease(ads(pt));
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
        aim.breathSwayScale = breath.scale(time);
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
        for (int k = 0; k < (shots.keyed() ? rd.pellets() : 1); k++) {
            Vec3 dir = shots.keyed() ? FireMath.pellet(z.dir(), cone, rd.patternDeg(), seed, k) : z.dir();
            ClientRounds.predict(rd.id(), p.getId(), shotSeq, at, dir.scale(speed).add(carrier),
                    shots.rttTicks() + ShotPrediction.ADOPT_SLACK_TICKS);
        }
        ViewObservers.get().ownShot(p, shotSeq, at, z.dir(), speed, preset,
                Vec3.directionFromRotation(p.getXRot() + off[1], p.getYRot() + off[0]));
    }

    /** Eye -> muzzle of the shot at offset {@code off} ({@link Zeroing#shotOrigin}). */
    private static Vec3 origin(LocalPlayer p, GunDef def, GunState s, Round rd, float[] off) {
        lead(LEAD);
        return Zeroing.shotOrigin(view.shotOrigin(p, def, s, ads.v(), sprint.v(), off, LEAD, ORIGIN), def, s, rd,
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
                Recoil.pitchFactor(r, ads.v(), posture, aim.rest) * Stats.eval(s, Stat.RECOIL_PITCH, 1) * scale,
                Recoil.yawFactor(r, ads.v(), posture, aim.rest) * Stats.eval(s, Stat.RECOIL_YAW, 1) * scale,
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
        GunAction shot = GunAnimator.shotAction(last, ads.v() > 0.5F);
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

    /** Shots due this tick ({@link ShotScheduler}); one {@link FireShot} per tick. */
    private static void fire(Minecraft mc, LocalPlayer p, ItemStack stack, GunDef def, boolean allowed) {
        boolean trigger = allowed && mc.options.keyAttack.isDown() && mc.screen == null;
        triggerHeld = trigger;
        GunState host = state(stack);
        Underbarrel.Armed armed = Underbarrel.armed(def, host);
        GunDef w = armed.def();
        long gameTime = mc.level.getGameTime();
        boolean moving = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) > ServerFire.MOVING;
        ShotScheduler.Result r = scheduler.tick(trigger, p.isSprinting(), clock, w, armed.state(),
                new ShotScheduler.Sink() {
                    private SightGeometry geometry;
                    private Round round;
                    private Vec3 origin;

                    @Override
                    public long seed(int index) {
                        return shots.shotSeed(index);
                    }

                    @Override
                    public GunLogic.Shot fire(GunDef weapon, GunState s, long seed) {
                        return GunLogic.fire(weapon, s, gameTime, seed, Durability.client());
                    }

                    @Override
                    public FireShot.Shot sample(float sub, GunState s, GunLogic.Shot sh) {
                        offsetAt(clock + (double) sub, ads.v(), tmp2);
                        view.turnLag(tmp2);
                        geometry = SightGeometry.active(def, host);
                        sightFlex(geometry.selection(), now(sub), SIGHT_FLEX);
                        round = Round.of(sh.round());
                        origin = origin(p, def, host, round, tmp2);
                        float cone = ServerFire.spread(w, s, AhfStance.posture(p), ads.v(), moving, air(), gameTime,
                                Durability.client()) * round.coneMul();
                        return new FireShot.Shot(sub, tmp2[0], tmp2[1], (float) origin.x, (float) origin.y,
                                (float) origin.z, SIGHT_FLEX[0], SIGHT_FLEX[1], cone);
                    }

                    @Override
                    public void dry(GunState s, boolean first) {
                        SoundSpec dry = s.bolt() == Bolt.JAMMED && w.sounds().containsKey("jam") ? w.sounds().get("jam")
                                : w.sounds().get("dryFire");
                        if (first && dry != null) {
                            GunFx.play(p, dry);
                        }
                    }

                    @Override
                    public void misfired() {
                        // Sent: the server rolls the same seed (MISFIRE ack), both rolls move on.
                        SoundSpec click = w.sounds().get("dryFire");
                        if (click != null) {
                            GunFx.play(p, click);
                        }
                    }

                    @Override
                    public void fired(ShotScheduler.Fired f) {
                        predict(p, f.before(), w, geometry, round, shots.seq() + f.index(), shots.shotSeed(f.index()),
                                tmp2, origin, f.shot().sightYaw(), f.shot().sightPitch(), f.shot().cone());
                        LAST_SHOT[0] = tmp2[0];
                        LAST_SHOT[1] = tmp2[1];
                        shot(w, f.after(), round, GunLogic.roundsLeft(w, f.after()) == 0, f.sub(), armed.under(),
                                (float) f.interval() / 20);
                    }
                });
        if (r.cancelSprint()) {
            p.setSprinting(false);
        }
        if (r.shots().isEmpty()) {
            return;
        }
        PacketDistributor.sendToServer(new FireShot(shots.seq(), clock,
                gameTime - AhfConfig.lagCompInterpTicks(), r.shots()));
        shots.sent(r.shots().size(), ticksTotal, armed.put(host, r.state()));
    }

    public static void onAck(ShotAck.Batch b) {
        shots.ack(b, ticksTotal);
        LocalPlayer p = Minecraft.getInstance().player;
        if (held == null || p.getMainHandItem().getItem() != held) {
            shots.dropOverlay();
        } else {
            shots.replay(held.def(), Guns.state(p.getMainHandItem()), Minecraft.getInstance().level.getGameTime(),
                    Durability.client());
        }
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
        anim.play(GunAnimator.shotAction(last, ads.v() > 0.5F), now);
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
        breath.rules(rules.breathHoldLimitTicks(), rules.breathHoldOverrunCooldownTicks(), rules.breathHoldMinStamina());
        autoCycle = rules.autoCycle();
        Durability.client(rules.durability());
    }

    public static void onSpreadKey(SpreadKey k) {
        shots.spreadKey(k.key());
    }

    public static void onBreathHoldState(BreathHoldState state) {
        breath.onState(state, clock);
    }

    private static void updateBreathHold(boolean eligible) {
        if (breath.update(GunKeys.BREATH_HOLD.isDown(), eligible, clock, aim.staminaFraction)) {
            aim.breathSwayScale = breath.scale(clock);
        }
    }

    private static void releaseBreathHold() {
        breath.release(GunKeys.BREATH_HOLD.isDown(), clock);
    }

    static void reset() {
        SightControl.reset();
        held = null;
        anim = null;
        slot = -1;
        adsTarget = false;
        rmb.off();
        holster.clear();
        ads.set(0);
        hold.set(0);
        sprint.set(0);
        bipod.set(0);
        keyLogic.clear();
        fireDef = null;
        under = false;
        underAt = -1;
        underAnim = null;
        deadzone[0] = deadzone[1] = 0;
        recoil.reset();
        hudUntil = -1;
        clock = 0;
        shots.reset();
        scheduler.reset();
        triggerHeld = false;
        breath.reset();
        WALK_SWAY.reset();
        view.resetTurnInertia();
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
        switch (holster.tick(mc.options.keyUse.isDown() || mc.options.keyAttack.isDown(), held != null,
                g == held && sel == slot, ticks / 20F)) {
            case RETURNED -> anim.cancel(ticks / 20F);
            case TAKEDOWN -> {
                if (takedown(p)) {
                    releaseBreathHold();
                    GunKeys.drain();
                    return;
                }
            }
            case HOLDING -> {
                releaseBreathHold();
                GunKeys.drain();
                ads.step(0, AdsRamp.step(held.def(), state(holster.stack()), aim.load, aim.fatigue));
                hold.step(0, AimInput.HOLD_STEP);
                return;
            }
            case IDLE, ENDED -> {
            }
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
            scheduler.floor(clock);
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
        keyLogic.tickUnder(s, now);
        boolean blocked = Gates.blocked(p);
        keys(p, def, s, blocked, now);
        GunAction act = anim.action(now);
        if (act != null && GunAnimator.reloading(act)) {
            hudUntil = Math.max(hudUntil, now + HUD_SHOW_S);
        }
        magSwap.tick(s.mag().orElse(null), act != null && GunAnimator.reloading(act), now, shots.rttTicks());

        if (blocked) {
            rmb.off();
        } else if (mc.screen != null) {
            rmb.cancel();
        } else {
            rmb.tick(mc.options.keyUse.isDown(), ticks);
        }
        boolean target = rmb.ads && !blocked && !Gates.adsRefused(p, def, s) && ActionGate.adsFree(act);
        if (rmb.ads && p.isSprinting()) {
            p.setSprinting(false);
        }
        requestAds(p, target);
        GunSoundEvents.localAds(p, def, target);
        hold.step(rmb.hold ? 1 : 0, AimInput.HOLD_STEP);

        readAim(p);
        updateBreathHold(g != null && g == held && sel == slot && !blocked && mc.screen == null);
        ads.step(target ? 1 : 0, AdsRamp.step(def, s, aim.load, aim.fatigue));
        groundEdge(p);
        WALK_SWAY.tick(p.walkDistO, p.walkDist, clock, (p.walkDist - p.walkDistO) / 0.6F, (float) ServerFire.MOVING,
                p.onGround() ? ads.v() * Sway.stanceFactor(aim) : 0, seed);
        sprint.step(p.isSprinting() ? 1 : 0, SPRINT_RATE);
        stride.shift();
        if (p.isSprinting() && p.onGround()) {
            stride.add((p.walkDist - p.walkDistO) / 0.6F);
        }
        SightControl.tick(def, Guns.state(stack), state(stack), now);
        act = anim.action(now);
        float sprinted = Smoothed.ease(Math.max(sprint.v(), Math.max(sprint.o(), sprint.oo())));
        fire(mc, p, stack, def, !blocked && !keyLogic.underPending()
                && !view.offAim(sprinted, Smoothed.ease(Math.min(ads.v(), ads.o())))
                && FireGates.allow(def) && ActionGate.triggerFree(act));
        s = state(stack);
        boolean empty = !GunLogic.tactical(def, s);
        bipod.step(aim.rest == Rest.BIPOD ? 1 : 0, Bipods.step(def, s));
        selector.step(def.fireModes().indexOf(keyLogic.selectorMode(s, now)), GunAnimator.selectorStep(def));
        anim.base(anim.baseFor(ads.v(), empty), now);
        anim.hints(ads.v());
        anim.stride(stride.v());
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
        holster.begin(old.copy(), now + d);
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
        magSwap.cancelSwap();
        ads.set(0);
        hold.set(0);
        bipod.set(0);
        keyLogic.clear();
        rmb.off();
        deadzone[0] = deadzone[1] = 0;
        view.resetTurnInertia();
        recoil.reset();
        WALK_SWAY.reset();
        shots.dropOverlay();
        scheduler.equip();
        seed = Seeded.playerSeed(p.getUUID());
        SightControl.reset();
        if (g == null) {
            anim = null;
            return;
        }
        fireDef = Underbarrel.armed(g.def(), Guns.state(stack)).def();
        under = Underbarrel.selected(Guns.state(stack)) != null;
        underAnim = null;
        selector.set(Math.max(0, g.def().fireModes().indexOf(Guns.state(stack).mode())));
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
            view.cycleScope(1);
        }
        keyLogic.begin(def, s, anim.action(now), blocked, now, new PlayerFacts(p));
        Underbarrel.Armed armed = keyLogic.armed();
        GunDef w = armed.def();
        KeyLogic.Reload wheel = keyLogic.wheelPick(MagSelect.takePick());
        if (wheel != null) {
            startReload(p, armed, wheel, now);
        }
        while (GunKeys.RELOAD.consumeClick()) {
            reloadDecision(p, armed, keyLogic.reloadClick(blocked), now);
        }
        reloadDecision(p, armed, keyLogic.reloadHeld(GunKeys.RELOAD.isDown()), now);
        while (GunKeys.SERVICE.consumeClick()) {
            hold(p, def, keyLogic.service(), now);
        }
        while (GunKeys.CLEAN.consumeClick()) {
            hold(p, def, keyLogic.clean(), now);
        }
        while (GunKeys.BARREL.consumeClick()) {
            if (keyLogic.barrel()) {
                anim.play(GunAction.BARREL_CHANGE, now);
                cues(p, def);
                send(GunActions.Kind.BARREL);
                hudUntil = now + HUD_SHOW_S;
            }
        }
        while (GunKeys.UNLOAD.consumeClick()) {
            GunAction unloadAction = keyLogic.unload();
            if (unloadAction != null) {
                if (armed.under()) {
                    underPlay(unloadAction, now);
                } else {
                    anim.play(unloadAction, now);
                }
                cues(p, w);
                send(GunActions.Kind.UNLOAD);
                hudUntil = now + HUD_SHOW_S;
                magSwap.unload(!GunLogic.internalFeed(w));
            }
        }
        while (GunKeys.MODE.consumeClick()) {
            if (keyLogic.mode()) {
                anim.play(GunAction.MODE_SWITCH, now);
                cues(p, w);
                send(GunActions.Kind.MODE);
                hudUntil = now + HUD_SHOW_S;
            }
        }
        boolean cycleClicked = false;
        while (GunKeys.CYCLE.consumeClick()) {
            cycleClicked = true;
        }
        if (keyLogic.cycle(cycleClicked, autoCycle)) {
            if (armed.under()) {
                underPlay(GunAction.CYCLE, now);
            } else {
                anim.play(GunAction.CYCLE, now);
            }
            cues(p, w);
            send(GunActions.Kind.CYCLE);
        }
        while (GunKeys.UNDERBARREL.consumeClick()) {
            if (keyLogic.underSwitch()) {
                PacketDistributor.sendToServer(new GunTune(GunTune.Op.UNDER, List.of(), keyLogic.underTo() ? 1 : 0, 0));
                hudUntil = now + HUD_SHOW_S;
            }
        }
        while (GunKeys.SIGHT.consumeClick()) {
            if (ads.v() > 0.5F) {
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
            KeyLogic.Light light = KeyLogic.light(def, s);
            PacketDistributor.sendToServer(new GunTune(GunTune.Op.LIGHT, List.of(), light.on(), light.laserOff()));
            if (light.messageKey() != null) {
                p.displayClientMessage(Component.translatable(light.messageKey()), true);
            }
        }
        while (GunKeys.ATTACHMENTS.consumeClick()) {
            if (keyLogic.attachments()) {
                Minecraft.getInstance().setScreen(new AttachScreen());
            }
        }
        while (GunKeys.INSPECT.consumeClick()) {
            KeyLogic.Inspect inspect = keyLogic.inspect();
            if (inspect != null) {
                if (inspect.under()) {
                    underPlay(inspect.clip(), now);
                } else {
                    anim.play(inspect.clip(), now);
                }
                cues(p, inspect.under() ? w : def);
            }
        }
    }

    private static void reloadDecision(LocalPlayer p, Underbarrel.Armed armed, @Nullable KeyLogic.ReloadDecision d,
                                       float now) {
        GunDef w = armed.def();
        switch (d) {
            case null -> {
            }
            case KeyLogic.Reload r -> startReload(p, armed, r, now);
            case KeyLogic.StopLoad x -> {
                float end = (armed.under() ? underAnim : anim).stopLoad(now);
                if (end >= 0) {
                    if (armed.under()) {
                        anim.mirror(underAnim, now);
                    }
                    GunFx.cancelAfter(p, end);
                    GunFx.action(p, w, GunAction.LOAD_END, end);
                    send(GunActions.Kind.RELOAD);
                }
            }
            case KeyLogic.Unjam x -> {
                if (armed.under()) {
                    underPlay(GunAction.UNJAM, now);
                } else {
                    anim.play(GunAction.UNJAM, now);
                }
                cues(p, w);
                send(GunActions.Kind.RELOAD);
                hudUntil = now + HUD_SHOW_S;
            }
            case KeyLogic.OpenWheel x -> {
                if (MagSelect.open(p, armed)) {
                    keyLogic.spend();
                }
            }
        }
    }

    private static void hold(LocalPlayer p, GunDef def, @Nullable KeyLogic.Hold h, float now) {
        if (h != null) {
            anim.hold(GunAction.SERVICE, now, h.ticks() / 20F);
            cues(p, def);
            send(h.command());
        }
    }

    private static void startReload(LocalPlayer p, Underbarrel.Armed armed, KeyLogic.Reload r, float now) {
        KeyLogic.ReloadPlan plan = r.plan();
        GunDef def = armed.def();
        GunState s = armed.state();
        switch (plan.kind()) {
            case QUICK -> anim.play(GunAction.RELOAD_QUICK, now);
            case INTERNAL -> {
                if (armed.under()) {
                    underAnim.load(plan.loops(), now);
                    anim.mirror(underAnim, now);
                } else {
                    anim.load(plan.loops(), now);
                }
            }
            case MAGAZINE -> {
                ItemStack st = p.getInventory().items.get(plan.slot());
                incoming = new MagIncoming(Guns.magRef(st).def(), MagFill.contents(st).total());
                magSwap.swap(s.mag().orElse(null), armed.under(), now);
                anim.sequence(GunActions.magazineSteps(def, s, incoming.rounds(), GunActions.seatedBoxed(s),
                        incoming.def().display().model() != null), now);
            }
        }
        hudUntil = now + HUD_SHOW_S;
        cues(p, def);
        send(GunActions.Kind.RELOAD, r.magSlot());
    }

    private record PlayerFacts(LocalPlayer p) implements KeyLogic.Facts {
        @Override
        public boolean offhandEmpty() {
            return p.getOffhandItem().isEmpty();
        }

        @Override
        public boolean magChoosable(Underbarrel.Armed armed) {
            return MagSelect.choosable(p, armed);
        }

        @Override
        public int acceptedRounds(GunDef def) {
            return LocalGun.acceptedRounds(p.getInventory(), def);
        }

        @Override
        public int magazineSlot(GunDef def, GunState s, int magSlot) {
            return GunActions.magazineSlot(p.getInventory(), def, s, magSlot);
        }

        @Override
        public Service.Pick servicePick(GunDef def, GunState s) {
            return Service.pick(def, s, p.getInventory().items);
        }

        @Override
        public boolean cleaningKit() {
            return Cleaning.kit(p.getInventory().items) >= 0;
        }

        @Override
        public boolean spareBarrel(GunDef def) {
            return GunActions.spare(p, def) != null;
        }

        @Override
        public boolean underMotions() {
            return anim.underMotions();
        }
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

    /** Mouse turn with a gun: zoom-scaled, through the deadzone; seated bipod => swing about it. */
    public static void turn(LocalPlayer p, double yRot, double xRot, Operation<Void> op) {
        if (held == null) {
            op.call(p, yRot, xRot);
            return;
        }
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        float z = ScopeMath.turnZoom(zoom(pt), view.scopeMagnification(), Smoothed.ease(ads(pt)),
                view.scopeShown());
        float r = Deadzone.radius(ClientConfig.DEADZONE.get().floatValue(),
                ServerConfig.DEADZONE_CAP.get().floatValue());
        float dYaw = (float) yRot * TURN_DEG / z;
        float dPitch = (float) xRot * TURN_DEG / z;
        // The inertial layer samples the full zoom-scaled input independently of Deadzone's camera split.
        view.turnInput(dYaw, dPitch, System.nanoTime());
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
                || holster.blocksInteract(false, held != null,
                p.getMainHandItem().getItem() == held && p.getInventory().selected == slot))) {
            e.setCanceled(true);
            e.setSwingHand(false);
        }
    }
}
