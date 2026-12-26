package com.wf.mineassault.gun.client;

import net.minecraft.world.InteractionHand;
import com.wf.wflib.armor.api.shield.Shields;
import com.wf.mineassault.gun.OffHand;
import com.wf.wflib.core.api.client.KeyClaims;
import com.wf.mineassault.fire.AltFeature;
import com.wf.mineassault.fire.TriggerClock;
import com.wf.mineassault.fire.TriggerInput;
import com.wf.mineassault.pack.def.Mechanics;
import com.wf.wflib.laser.api.client.LocalBeams;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.wf.ahf.client.StanceClient;
import com.wf.ahf.config.AhfConfig;
import com.wf.ahf.stance.*;
import com.wf.mineassault.aim.*;
import com.wf.mineassault.aim.client.FreeLook;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.aim.client.WeightClient;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.attach.*;
import com.wf.mineassault.attach.client.AttachScreen;
import com.wf.mineassault.fire.*;
import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.pack.api.feature.GunFeature;
import com.wf.mineassault.pack.api.feature.Features;
import com.wf.mineassault.fx.client.GunSoundEvents;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import com.wf.wflib.armor.api.exo.Exo;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.core.api.Seeded;
import com.wf.wflib.recoil.api.RecoilResponse;
import com.wf.wflib.recoil.api.RecoilRing;
import com.wf.wflib.round.api.ImpactTrigger;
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
import com.wf.wflib.magazine.api.MagContents;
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
import java.util.Optional;

/**
 * The local player's held gun: equip, keys, ADS, predicted timed actions and shots, aim offsets, recoil camera.
 * Client thread. {@link #clock}: client ticks in world, monotonic per session (pause stops it) = fire + sway time.
 * Shots predicted on an overlay state until every seq is acked: per ack batch, the stack's (server) state with the
 * still-unacked shots consumed again.
 */
public final class LocalGun {
    static final float SPRINT_RATE = 0.15F;
    /** Scroll zoom share closed per tick: ~0.15 s. */
    static final float SCROLL_EASE = 0.5F;
    static final float HUD_SHOW_S = 3.0F;
    static final float HUD_FADE_S = 0.6F;
    /** Degrees per {@code Entity.turn} unit. */
    public static final float TURN_DEG = 0.15F;
    private static final boolean WEIGHT = ModList.get().isLoaded("wfweight");

    /** Rebased to 0 on equip: float {@link #now} keeps sub-tick precision. */
    private static int ticks;
    private static long clock;
    private static final ShotPrediction shots = new ShotPrediction();
    private static final ShotScheduler scheduler = new ShotScheduler();
    private static final ShotScheduler altScheduler = new ShotScheduler();
    private static final TriggerClock mainTrigger = new TriggerClock();
    private static final TriggerClock altTrigger = new TriggerClock();
    private static boolean triggerHeld;
    /** {@link #progress} of the main trigger. */
    private static float triggerProgress;
    private static final BreathHoldClient breath = new BreathHoldClient(
            hold -> PacketDistributor.sendToServer(new BreathHoldCommand(hold)), WEIGHT);
    private static final WalkSway WALK_SWAY = new WalkSway();
    private static final GroundEdge ground = new GroundEdge();
    private static final Vector3f FRAME_KICK = new Vector3f(), FRAME_WALK = new Vector3f();
    private static final float[] FRAME_OFFSET = new float[2], FRAME_LEAD = new float[2];
    /** Server {@code cycleAction} AUTOMATIC: spent manual action cycles once the fire clip ends. */
    private static boolean autoCycle = true;
    /** Server {@code manualCharge}: closed-bolt charging waits for {@link GunKeys#CYCLE}. */
    private static boolean manualCharge;
    private static int slot = -1;
    @Nullable
    private static GunItem held;
    @Nullable
    private static GunAnimator anim;
    private static final AimInput rmb = new AimInput();
    private static boolean adsTarget;
    private static final Smoothed ads = new Smoothed();
    private static final Smoothed hold = new Smoothed();
    /** Free-look key + scroll in ADS: held extra zoom ({@link AimInput#scroll}); dropped by a free look or leaving ADS. */
    private static final Smoothed scrollZoom = new Smoothed().set(1);
    private static float scrollWanted = 1;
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
    private static final Vector3f ORIGIN = new Vector3f();
    private static final float[] LEAD = new float[2];
    private static final float[] RAY_OFFSET = new float[2];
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

    static boolean manualCharge() {
        return manualCharge;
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
    /** Main trigger's pull / charge fraction or spin, 0..1. */
    public static float triggerProgress() {
        return triggerProgress;
    }

    public static boolean triggerHeld() {
        return triggerHeld;
    }

    public static boolean altTriggerHeld() {
        return altTrigger.down();
    }

    @Nullable
    public static MagIncoming incoming() {
        return magSwap.incoming();
    }

    public static boolean unloadPending() {
        return magSwap.unloadPending();
    }

    public static boolean swapPending() {
        return magSwap.swapPending();
    }

    /**
     * Hold editor preview clock: the animation clock ({@link #now}) can be held / shifted so a clip can be paused,
     * scrubbed and stepped. {@code clockShift}: virtual = real - shift; held => constant {@code clockHeldAt}. Reset on
     * leaving the editor.
     */
    private static float clockShift, clockHeldAt;
    private static boolean clockHeld;

    private static float realNow() {
        return ticks / 20F;
    }

    /** Hold editor: {@code a}'s clip now, whatever the gun's state (no ammo, no key logic, nothing sent to the server). */
    public static void preview(com.wf.mineassault.pack.def.GunAction a) {
        previewAction = a;
        if (anim != null) {
            anim.play(a, now(0));
        }
    }

    /** The clip the editor last started: a seek brings it back once the animator has dropped it. */
    private static com.wf.mineassault.pack.def.GunAction previewAction;

    public static boolean previewBusy() {
        return anim != null && anim.busy(now(0));
    }

    /** Seconds into the running clip, clamped to its length. */
    public static float previewTime() {
        return anim == null ? 0 : Mth.clamp(now(0) - anim.actionStartS(), 0, previewLength());
    }

    public static float previewLength() {
        return anim == null ? 0 : Math.max(0, anim.actionEndS() - anim.actionStartS());
    }

    public static boolean previewHeld() {
        return clockHeld;
    }

    public static void previewHold(boolean hold) {
        if (hold == clockHeld) {
            return;
        }
        if (hold) {
            clockHeldAt = now(0);
        } else {
            clockShift = realNow() - clockHeldAt;
        }
        clockHeld = hold;
    }

    /** Jump to {@code t} s into the running clip (held stays held). */
    public static void previewSeek(float t) {
        if (anim == null) {
            return;
        }
        float into = Mth.clamp(t, 0, previewLength());
        float at = anim.actionStartS() + into;
        if (previewAction != null && !anim.busy(at)) {
            // the clip ran out (the animator cleared it): start it again so that `at` lands `into` s inside it
            anim.play(previewAction, at - into);
        }
        if (clockHeld) {
            clockHeldAt = at;
        } else {
            clockShift = realNow() - at;
        }
    }

    public static void previewClockReset() {
        clockHeld = false;
        clockShift = 0;
    }

    public static float now(float partialTick) {
        return clockHeld ? clockHeldAt : (ticks + partialTick) / 20F - clockShift;
    }

    /** Shown linear ADS progress at {@code pt} (x free look {@link FreeLook#away}); viewmodel + zoom ease it. */
    public static float ads(float pt) {
        return ads.lerp(pt) * (1 - FreeLook.away());
    }

    /** Linear ADS progress at {@code pt}, free look ignored: body pose, shots. */
    public static float shouldered(float pt) {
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
        float now = now(pt);
        offset(Minecraft.getInstance(), pt, FRAME_OFFSET);
        lead(FRAME_LEAD);
        return GunFrame.assemble(pt, held, holster.stack(), equipped(p), LocalGun::state, anim, underAnim,
                underHold(now), now, ads(pt), sprint, stride, bipod.lerp(pt), selector, triggerHeld, magSwap.incoming(),
                magSwap.unloadPending(), magSwap.swapPending(), stanceFactor(), kick(pt, FRAME_KICK), kickRoll(pt),
                kickTilt(pt), walkShift(pt, FRAME_WALK), FRAME_OFFSET, FRAME_LEAD);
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
     * hold / scroll zoom.
     */
    public static float zoom(float pt) {
        float sight = SightControl.zoom(now(pt));
        float a = Ease.smooth(ads(pt));
        return ScopeMath.worldDivisor(sight, refZoom(), a, AimInput.zoom(scrollZoom.lerp(pt), holdMax(sight, a),
                Ease.smooth(hold.lerp(pt))));
    }

    /** {@link AimInput#holdMax} through the shown PiP scope's magnification. */
    private static float holdMax(float sight, float adsEased) {
        ViewPort v = ViewPort.get();
        return AimInput.holdMax(sight * (v.scopeShown() ? v.scopeMagnification() : 1), adsEased);
    }

    /** Free-look key + wheel while aimed: held extra zoom; true => consumed. */
    public static boolean scroll(double notches) {
        if (held == null || !rmb.ads || ads.v() < 0.5F || notches == 0) {
            return false;
        }
        scrollWanted = AimInput.scroll(scrollWanted, notches, holdMax(SightControl.zoom(now(0)), 1));
        return true;
    }

    /** Free-look turn divisor: world zoom (camera, not the scope picture); 1 without a gun. */
    public static float lookZoom() {
        return held == null ? 1 : zoom(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
    }

    /** Free look turned the head: scroll zoom off. */
    public static void freeLooked() {
        scrollWanted = 1;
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
        return held == null || !triggerHeld && rmb.sprintAllowed(ads.v());
    }

    /** HUD opacity [0, 1]: timed actions, mag check and inspect commits show it, then it fades. */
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
        return WalkSway.air(ground.onGround(), ground.age());
    }

    /** {@link WalkSway#shift} at {@code pt}, view m. */
    public static Vector3f walkShift(float pt, Vector3f out) {
        return WALK_SWAY.shift(clock + pt, out);
    }

    /** Weapon offset from the camera, degrees {@code [yaw, pitch]}: sway + deadzone + recoil lead. */
    public static void offset(Minecraft mc, float pt, float[] out) {
        offsetAt(clock + pt, ads(pt), out);
    }

    /** ADS share kept: kick back, tilt, shake (user 2026-12-05: heavy limit, sight picture clear). */
    static final float ADS_KICK = 0.3F, ADS_TILT = 0.1F, ADS_SHAKE = 0.1F;
    /** Camera punch: share of the climb posture / rest took off ({@link #punch}) shown, deg. */
    static final RecoilResponse PUNCH = new RecoilResponse(0.6F, new RecoilResponse.Spring(30, 0.55F),
            Float.MAX_VALUE);

    /**
     * Visual kick, view m (+y up, +z back). Translation: bore keeps the aim.
     */
    public static Vector3f kick(float pt, Vector3f out) {
        GunDef.Visual.Kick k = fireDef.recoil().visual().kick();
        float back = k.back().at(recoil, now(pt), RecoilRing.PITCH) * Mth.lerp(ads(pt), 1, ADS_KICK);
        return out.set(0, back * k.rise(), back);
    }

    /** Viewmodel muzzle-up, deg: rounds follow the barrel ({@link ViewPort#shotTurn}), camera unchanged. */
    public static float kickTilt(float pt) {
        GunDef.Visual.Kick k = fireDef.recoil().visual().kick();
        return k.tilt() * k.back().at(recoil, now(pt), RecoilRing.PITCH) * Mth.lerp(ads(pt), 1, ADS_TILT);
    }

    /** Camera punch, deg up; render only (aim, rounds unchanged). */
    public static float punch(float pt) {
        return held == null ? 0 : punch * PUNCH.at(recoil, now(pt), RecoilRing.PITCH);
    }

    /** Camera roll shake, deg clockwise; render only. */
    public static float shake(float pt) {
        return held == null ? 0 : fireDef.recoil().visual().shake().at(recoil, now(pt), RecoilRing.ROLL)
                * Mth.lerp(ads(pt), 1, ADS_SHAKE);
    }

    /** Visual roll, deg clockwise, about a view-parallel axis ({@code WeaponPose.roll}): bore direction kept. */
    public static float kickRoll(float pt) {
        return fireDef.recoil().visual().roll().response().at(recoil, now(pt), RecoilRing.ROLL);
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
                : Ease.smooth(ads(pt));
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
        // asked for outside a tick too (a held beam's render), before any gun is equipped
        if (fireDef != null) {
            recoil.flipAt(fireDef.recoil().profile(), now(0) + (float) (time - clock) / 20F, tmp);
        }
        out[0] += deadzone[0] + tmp[0];
        out[1] += deadzone[1] + tmp[1];
    }

    /**
     * Local rounds: every pellet leaves now along the server's spread ({@code ClientRounds.predict}) from
     * {@code origin} (eye -> muzzle, clipped as the server does); the server rounds of this seq adopt them in pellet
     * order, none within RTT + 2 ticks (refused) => gone. Rockets, guided, steered: not predicted.
     */
    private static void predict(LocalPlayer p, GunState s, GunDef def, SightGeometry geometry, Round rd, int shotSeq,
                                long seed, float[] off, Vec3 origin, float sightYaw, float sightPitch, float cone,
                                Mechanics.Trigger trigger, float charge) {
        KineticPreset preset = KineticPresets.get(rd.id());
        // a FLIGHT effect may turn the round in the air (a steered rocket): a predicted copy would ignore the resync
        if (rd.motor() != null || def.guided() != null || preset == null || featureLaunches(def)
                || preset.hasEffects(ImpactTrigger.FLIGHT)) {
            return;
        }
        ShotRules.Launch l = ShotRules.launch(def, s, rd, trigger, charge);
        Vec3 at = ShotRules.clip(p, p.getEyePosition(), origin);
        Zeroing.Solution z = Zeroing.sighted(geometry, preset,
                barrel(p, off), l.speed(),
                at.subtract(p.getEyePosition()), sightYaw, sightPitch);
        Vec3 carrier = ShotRules.carrier(p);
        Vec3 drawnFrom = ViewPort.get().drawnMuzzle(p, def);
        if (drawnFrom != null && (at.distanceToSqr(p.getEyePosition().add(origin)) > 1e-6
                || (at.distanceToSqr(drawnFrom) > 1e-12
                && ShotRules.clip(p, at, drawnFrom.subtract(at)).distanceToSqr(drawnFrom) > 1e-6))) {
            drawnFrom = null;
        }
        for (int k = 0; k < (shots.keyed() ? rd.pellets() : 1); k++) {
            ClientRounds.predict(rd.id(), p.getId(), shotSeq, at, shots.keyed() ? l.pellet(z.dir(), cone, seed, k, carrier)
                    : z.dir().scale(l.speed()).add(carrier), shots.rttTicks() + ShotPrediction.ADOPT_SLACK_TICKS, drawnFrom);
        }
        ViewPort.get().ownShot(p, shotSeq, at, z.dir(), l.speed(), preset, barrel(p, off));
    }

    /** Barrel direction at weapon offset {@code off}, turned as of the last {@link ViewPort#shotOrigin}. */
    private static Vec3 barrel(LocalPlayer p, float[] off) {
        float[] turn = ViewPort.get().shotTurn();
        return ShotRules.barrel(p.getXRot() + off[1], p.getYRot() + off[0], turn[0], turn[1]);
    }

    /** Eye -> muzzle of the shot at offset {@code off} ({@link Zeroing#shotOrigin}). */
    private static Vec3 origin(LocalPlayer p, GunDef def, GunState s, Round rd, float[] off) {
        lead(LEAD);
        Vector3f muzzle = ViewPort.get().shotOrigin(p, def, s, ads.v(), sprint.v(), off, LEAD, ORIGIN);
        return Zeroing.shotOrigin(muzzle, def, s, rd, barrel(p, off));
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
        double speed = ShotRules.launch(a.def(), a.state(), zeroRound).speed();
        SightGeometry geometry = SightGeometry.active(def, s);
        sightFlex(geometry.selection(), now(0), SIGHT_FLEX);
        return (o == null ? Zeroing.sighted(geometry, preset, aim, speed, SIGHT_FLEX[0], SIGHT_FLEX[1])
                : Zeroing.sighted(geometry, preset, aim, speed, o, SIGHT_FLEX[0], SIGHT_FLEX[1])).dir();
    }

    /**
     * Next shot at {@code pt} as {@link #fire} samples it: {@code {eye -> muzzle, launch direction}}; none loaded =>
     * eye and the sight line.
     */
    static Vec3[] shotRay(LocalPlayer p, GunDef def, GunState s, float pt) {
        offset(Minecraft.getInstance(), pt, RAY_OFFSET);
        ViewPort.get().turnLag(RAY_OFFSET);
        float[] turn = ViewPort.get().shotTurn();
        lead(LEAD);
        ViewPort.get().shotOrigin(p, def, s, ads.v(), sprint.v(), RAY_OFFSET, LEAD, ORIGIN);
        Vec3 aim = ShotRules.barrel(p.getViewXRot(pt) + RAY_OFFSET[1], p.getViewYRot(pt) + RAY_OFFSET[0], turn[0],
                turn[1]);
        Underbarrel.Armed a = Underbarrel.armed(def, s);
        nextRound(a.def(), a.state());
        if (zeroRound == null) {
            return new Vec3[]{Vec3.ZERO, aim};
        }
        Vec3 o = origin(p, def, s, zeroRound, RAY_OFFSET);
        return new Vec3[]{o, zeroed(def, s, aim, o)};
    }

    private static void nextRound(GunDef def, GunState s) {
        if (s != zeroState) {
            zeroState = s;
            GunLogic.Shot sh = GunLogic.consume(def, s);
            zeroRound = sh == null ? null : Round.of(sh.round());
        }
    }

    /** {@code round} null (cook-off) => the reference shot. */
    private static void recoilShot(GunDef def, GunState s, @Nullable Round round, float loadedKg, float now,
                                   Posture posture) {
        GunDef.Recoil r = def.recoil();
        LocalPlayer p = Minecraft.getInstance().player;
        float brace = Recoil.brace(r, posture, aim.rest);
        ShotRules.Kick k = ShotRules.kick(def, s, round, loadedKg, ads.v(), posture, aim.rest, aim.fatigue, recoil.gap(now), air(),
                ShotRules.moving(p.getX() - p.xo, p.getZ() - p.zo), !p.getOffhandItem().isEmpty(),
                (float) Exo.recoilMul(p));
        recoil.shot(r.profile(), seed, now, k.pitch(), k.yaw(), Recoil.visualGain(brace, posture),
                r.visual().roll().jitter(), k.stretch());
        punch = 1 - brace;
    }

    /**
     * One predicted round ({@code round}) of weapon {@code def} left {@code sub} ticks after this tick; underbarrel =>
     * its fire clip, on the host too while its motions are armed (ends the host's running action).
     */
    private static void shot(GunDef def, GunState s, Round round, float loadedKg, boolean last, float sub,
                             boolean under, float cycleS) {
        float now = now(sub);
        Posture posture = AhfStance.posture(Minecraft.getInstance().player);
        recoilShot(def, s, round, loadedKg, now, posture);
        GunAction shot = GunAnimator.shotAction(last, ads.v() > 0.5F);
        (under ? underAnim : anim).play(shot, now, cycleS);
        if (under && anim.underMotions()) {
            anim.play(shot, now, cycleS);
        }
        GunFx.shotAt(Minecraft.getInstance().player, def, s, round.id(), last, now, round);
    }

    /** Sounds ({@code def}'s) + third-person clip of the action {@link #anim} just queued. */
    /** Running action's cues => replaced: an interruptible inspect's pending sounds die with it. */
    private static void cues(LocalPlayer p, GunDef def) {
        cues(p, def, null);
    }

    /** {@code racked}: {@link GunFx#action(Entity, GunDef, GunAction, float, ResourceLocation)}. */
    private static void cues(LocalPlayer p, GunDef def, @Nullable ResourceLocation racked) {
        GunFx.cancel(p);
        anim.steps((a, off) -> GunFx.action(p, def, a, off, racked));
    }

    /** Trigger + alt-fire key this tick: edges, held emission, shots. */
    private static void fire(Minecraft mc, LocalPlayer p, ItemStack stack, GunDef def, boolean allowed) {
        boolean trigger = allowed && mc.options.keyAttack.isDown() && mc.screen == null;
        triggerHeld = trigger;
        GunState host = state(stack);
        Underbarrel.Armed armed = Underbarrel.armed(def, host);
        Mechanics m = armed.def().mechanics();
        Mechanics.AltFire alt = m.alt();
        boolean altKey = allowed && mc.screen == null
                && (GunKeys.ALT_FIRE.isDown() || altOnAim(m) && mc.options.keyUse.isDown());
        while (GunKeys.ALT_FIRE.consumeClick()) {
            if (allowed && alt != null && alt.feature() != null) {
                PacketDistributor.sendToServer(new AltFeature());
            }
        }
        triggerFired(mc, p, stack, def, armed, trigger, false, scheduler, mainTrigger);
        if (m.altShot()) {
            triggerFired(mc, p, stack, def, armed, altKey, true, altScheduler, altTrigger);
        }
        Mechanics.Trigger main = m.effective(armed.state().mode(), false).trigger();
        triggerProgress = progress(main, mainTrigger);
        anim.spin(main instanceof Mechanics.Trigger.Windup ? triggerProgress : 0);
        // Pull fired => trigger stays back (hammer down) until released.
        anim.trigger(triggerProgress, !(main instanceof Mechanics.Trigger.Pull) ? Float.NaN
                : !mainTrigger.down() ? 0 : Double.isNaN(mainTrigger.pressT()) ? 1 : triggerProgress);
    }

    /** {@code tc}'s readiness of {@code t}: pull / charge fraction, spin; 0 idle. Drives {@code trigger_progress}. */
    private static float progress(Mechanics.Trigger t, TriggerClock tc) {
        double now = clock;
        return (float) switch (t) {
            case Mechanics.Trigger.Instant i -> 0;
            case Mechanics.Trigger.Windup w -> tc.spin(now, w);
            case Mechanics.Trigger.Pull pull -> tc.down() && !Double.isNaN(tc.pressT())
                    ? Math.clamp((now - tc.pressT()) / (pull.time() * 20), 0, 1) : 0;
            case Mechanics.Trigger.Charge c -> tc.down() ? tc.charge(now, c) : 0;
        };
    }

    /**
     * One trigger's tick: edge into {@code tc} (sent when the server times it), held delivery => per-tick input +
     * own beam; else shots due ({@link ShotScheduler}), one {@link FireShot} per tick.
     */
    private static void triggerFired(Minecraft mc, LocalPlayer p, ItemStack stack, GunDef def,
                                     Underbarrel.Armed armed, boolean trigger, boolean alt, ShotScheduler sched,
                                     TriggerClock tc) {
        GunState host = state(stack);
        GunDef w = armed.def();
        Mechanics.Effective eff = w.mechanics().effective(armed.state().mode(), alt);
        boolean edge = trigger != tc.down();
        tc.edge(trigger, clock, eff.trigger());
        boolean held = eff.delivery().held();
        if (held && trigger || edge && (held || !(eff.trigger() instanceof Mechanics.Trigger.Instant))) {
            offset(mc, 1, tmp2);
            ViewPort.get().turnLag(tmp2);
            Vec3 o = held ? heldMuzzle(p, def, host, tmp2) : Vec3.ZERO;
            float[] turn = ViewPort.get().shotTurn();
            PacketDistributor.sendToServer(new TriggerInput(alt, trigger, clock, tmp2[0], tmp2[1], (float) o.x,
                    (float) o.y, (float) o.z, held ? turn[0] : 0, held ? turn[1] : 0,
                    mc.level.getGameTime() - AhfConfig.lagCompInterpTicks()));
            SoundSpec spin = edge ? GunSoundKeys.spin(w, eff.trigger(), trigger) : null;
            if (spin != null) {
                GunFx.play(p, spin);
            }
            boolean firing = held && trigger && tc.allows(eff.trigger(), clock) && GunLogic.roundsLeft(w, armed.state()) > 0;
            if (firing) {
                GunFx.heldFiring(p);
                // from the first held tick, as the server's HeldFire counts for everyone else
                if (HELD_SOUND_TICKS[alt ? 1 : 0]++ % HeldFire.LOOP_SOUND_TICKS == 0) {
                    GunFx.heldLoop(p, w);
                }
                if (eff.delivery() instanceof Mechanics.Delivery.Beam b && !featureDrawsHeld(w)) {
                    ownBeam(p, o, tmp2, b);
                }
            }
        }
        if (!(held && trigger)) {
            HELD_SOUND_TICKS[alt ? 1 : 0] = 0;
        }
        if (held) {
            return;
        }
        long gameTime = mc.level.getGameTime();
        boolean moving = ShotRules.moving(p.getX() - p.xo, p.getZ() - p.zo);
        ShotScheduler.Result r = sched.tick(trigger, p.isSprinting(), clock, w, armed.state(), eff, tc, alt,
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
                        ViewPort.get().turnLag(tmp2);
                        geometry = SightGeometry.active(def, host);
                        sightFlex(geometry.selection(), now(sub), SIGHT_FLEX);
                        round = Round.of(sh.round());
                        origin = origin(p, def, host, round, tmp2);
                        float cone = ShotRules.cone(w, s, round, AhfStance.posture(p), ads.v(), moving, air(), gameTime,
                                Durability.client(), !p.getOffhandItem().isEmpty());
                        return new FireShot.Shot(sub, tmp2[0], tmp2[1], (float) origin.x, (float) origin.y,
                                (float) origin.z, SIGHT_FLEX[0], SIGHT_FLEX[1], cone,
                                ViewPort.get().shotTurn()[0], ViewPort.get().shotTurn()[1]);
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
                                tmp2, origin, f.shot().sightYaw(), f.shot().sightPitch(), f.shot().cone(),
                                eff.trigger(), f.charge());
                        LAST_SHOT[0] = tmp2[0];
                        LAST_SHOT[1] = tmp2[1];
                        shot(w, f.after(), round, ShotRules.loadedKg(def, host, armed, f.after()),
                                GunLogic.roundsLeft(w, f.after()) == 0, f.sub(), armed.under(),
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
                gameTime - AhfConfig.lagCompInterpTicks(), r.shots(), alt));
        shots.sent(r.shots().size(), ticksTotal, armed.put(host, r.state()));
    }

    private static boolean altOnAim(Mechanics m) {
        return m.alt() != null && m.alt().aim();
    }

    /** Ticks each trigger (primary, alt) has held its delivery, for the own {@code heldLoop} sound. */
    private static final int[] HELD_SOUND_TICKS = new int[2];

    /** Eye -> drawn muzzle at weapon offset {@code off}, world axes; model still loading => the eye. */
    private static Vec3 heldMuzzle(LocalPlayer p, GunDef def, GunState s, float[] off) {
        lead(LEAD);
        Vector3f o = ViewPort.get().shotOrigin(p, def, s, ads.v(), sprint.v(), off, LEAD, ORIGIN);
        return o == null ? Vec3.ZERO : new Vec3(o.x, o.y, o.z);
    }

    /** A gun feature draws the held delivery itself (wfntm's gluon gun: NTM's beam). */
    private static boolean featureLaunches(GunDef def) {
        boolean[] does = {false};
        Features.each(def.mechanics().features(), GunFeature.class, (f, c) -> does[0] |= f.launchesShots());
        return does[0];
    }

    private static boolean featureDrawsHeld(GunDef def) {
        boolean[] draws = {false};
        Features.each(def.mechanics().features(), GunFeature.class, (f, c) -> draws[0] |= f.drawsHeld());
        return draws[0];
    }

    /** Owner's beam (the server's excludes the owner), drawn muzzle -> first hit, this tick. */
    private static void ownBeam(LocalPlayer p, Vec3 muzzle, float[] off, Mechanics.Delivery.Beam b) {
        Vec3 from = p.getEyePosition().add(muzzle);
        Vec3 dir = barrel(p, off);
        Vec3 to = from.add(dir.scale(b.range()));
        HitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS) {
            to = hit.getLocation();
        }
        EntityHitResult e = ProjectileUtil.getEntityHitResult(p.level(), p, from, to, new AABB(from, to).inflate(1),
                x -> x.isPickable() && !x.isSpectator() && x.getRootVehicle() != p.getRootVehicle(), 0);
        if (e != null) {
            to = e.getLocation();
        }
        LocalBeams.draw(from, to, b.color());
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
            magSwap.seatsNone();
            anim.play(a, now(0));
            cues(p, held.def());
        }
    }

    /** Server cook-off of the held gun: nothing predicted => recoil + shot clip + local FX now. */
    public static void cookOff(@Nullable ResourceLocation fired) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (held == null || anim == null || p == null) {
            return;
        }
        GunState s = Guns.state(p.getMainHandItem());
        boolean last = GunLogic.roundsLeft(held.def(), s) == 0;
        float now = now(0);
        Posture posture = AhfStance.posture(p);
        recoilShot(held.def(), s, null, (float) Weights.gun(held.def(), s), now, posture);
        anim.play(GunAnimator.shotAction(last, ads.v() > 0.5F), now);
        GunFx.shot(p, held.def(), s, fired, last, true, null);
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
        manualCharge = rules.manualCharge();
        Durability.client(rules.durability());
        aim.tuning = rules.sway();
    }

    public static void onSpreadKey(SpreadKey k) {
        shots.spreadKey(k.key());
    }

    public static void onBreathHoldState(BreathHoldState state) {
        breath.onState(state, clock);
    }

    /** Arma: RMB hold in ADS = breath hold. */
    private static boolean breathKey() {
        return rmb.hold && rmb.ads;
    }

    private static void updateBreathHold(boolean eligible) {
        if (breath.update(breathKey(), eligible, clock, aim.staminaFraction)) {
            aim.breathSwayScale = breath.scale(clock);
        }
    }

    private static void releaseBreathHold() {
        breath.release(breathKey(), clock);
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
        scrollZoom.set(1);
        scrollWanted = 1;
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
        altScheduler.reset();
        mainTrigger.reset();
        altTrigger.reset();
        triggerHeld = false;
        triggerProgress = 0;
        breath.reset();
        WALK_SWAY.reset();
        ViewPort.get().resetTurnInertia();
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
                scrollWanted = 1;
                scrollZoom.put(1);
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
        boolean offFloor = FloorGun.returns(p);
        if (held == null) {
            releaseBreathHold();
            GunKeys.drain();
            return;
        }
        float now = ticks / 20F;
        GunDef def = held.def();
        GunState s = state(stack);
        if (offFloor) {
            anim.equip(!GunLogic.tactical(def, s), now);
            cues(p, def);
        }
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
        if (anim.claimReveal(now)) {
            hudUntil = now + HUD_SHOW_S;
        }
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
            rmb.tick(mc.options.keyUse.isDown() && !altOnAim(Underbarrel.armed(def, s).def().mechanics()), ticks,
                    OffHand.shield(p) ? SHIELD_HOLD_TICKS : AimInput.HOLD_TICKS);
        }
        if (Gates.adsRefused(p, def, s)) {
            rmb.ads = false; // toggled on unseen, it kept a hip-carried gun from sprinting
        }
        boolean shieldUp = raiseShield(mc, p, rmb.hold && act == null);
        boolean target = rmb.ads && !shieldUp && !blocked && ActionGate.adsFree(act);
        if (rmb.ads && p.isSprinting()) {
            p.setSprinting(false);
        }
        requestAds(p, target);
        GunSoundEvents.localAds(p, def, target);
        hold.step(rmb.hold && !shieldUp ? 1 : 0, AimInput.HOLD_STEP);
        if (!target) {
            scrollWanted = 1;
        }
        scrollZoom.put(scrollZoom.v() + (scrollWanted - scrollZoom.v()) * SCROLL_EASE);

        readAim(p);
        updateBreathHold(g != null && g == held && sel == slot && !blocked && mc.screen == null);
        ads.step(target ? 1 : 0, AdsRamp.step(def, s, aim.load, aim.fatigue));
        groundEdge(p);
        WALK_SWAY.tick(p.walkDistO, p.walkDist, clock, (p.walkDist - p.walkDistO) / 0.6F, (float) ShotRules.MOVING,
                p.onGround() ? ads.v() * Sway.stanceFactor(aim) : 0, seed);
        sprint.step(p.isSprinting() ? 1 : 0, SPRINT_RATE);
        stride.shift();
        if (p.isSprinting() && p.onGround()) {
            stride.add((p.walkDist - p.walkDistO) / 0.6F);
        }
        SightControl.tick(def, Guns.state(stack), state(stack), now);
        act = anim.action(now);
        fire(mc, p, stack, def, !blocked && !keyLogic.underPending()
                && FireGates.allow(def) && ActionGate.triggerFree(act));
        s = state(stack);
        boolean empty = !GunLogic.tactical(def, s);
        bipod.step(aim.rest == Rest.BIPOD ? 1 : 0, Bipods.step(def, s));
        selector.step(def.fireModes().indexOf(keyLogic.selectorMode(s, now)), GunAnimator.selectorStep(def));
        anim.base(anim.baseFor(ads.v(), empty), now);
        anim.jammed(s.bolt() == Bolt.JAMMED, now);
        anim.hints(ads.v());
        anim.stride(stride.v());
    }

    /** Right click held this long raises the off-hand shield; shorter toggles ADS. */
    private static final int SHIELD_HOLD_TICKS = 2;

    /** Raised = vanilla item use, off hand (synced; released by vanilla with the key). @return up; ADS dropped */
    private static boolean raiseShield(Minecraft mc, LocalPlayer p, boolean wanted) {
        boolean up = Shields.raised(p);
        if (up && !wanted) {
            mc.gameMode.releaseUsingItem(p);
            return false;
        }
        if (!wanted || !OffHand.shield(p)) {
            return false;
        }
        if (!up) {
            mc.gameMode.useItem(p, InteractionHand.OFF_HAND);
        }
        rmb.ads = false;
        return true;
    }

    /** Takeoff / landing => {@link WalkSway#impact}; landing strength from the last airborne fall speed. */
    private static void groundEdge(LocalPlayer p) {
        switch (ground.tick(p.onGround(), p.getDeltaMovement().y)) {
            case LAND -> WALK_SWAY.impact(clock, ground.landSpeed() / WalkSway.FULL_FALL, false, seed);
            case TAKEOFF -> WALK_SWAY.impact(clock, 1, true, seed);
            case NONE -> {
            }
        }
    }

    /**
     * Frame start: recoil per frame, through the deadzone (view rotation is not tick-lerped => a tick step would
     * saw-tooth the sight).
     */
    static void onFrame(RenderFrameEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || held == null || mc.isPaused()) {
            return;
        }
        frameNow = now(e.getPartialTick().getGameTimeDeltaPartialTick(false));
        recoil.step(fireDef.recoil().profile(), frameNow, tmp);
        if (tmp[0] != 0 || tmp[1] != 0) {
            // Arma: recoil feeds the weapon offset like the mouse => compensation cancels inside the deadzone.
            Deadzone.move(deadzone, tmp[0], tmp[1], deadzoneRadius(), tmp);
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
        previewClockReset();
        held = g;
        slot = sel;
        magSwap.cancelSwap();
        ads.set(0);
        hold.set(0);
        scrollZoom.set(1);
        scrollWanted = 1;
        bipod.set(0);
        keyLogic.clear();
        rmb.off();
        deadzone[0] = deadzone[1] = 0;
        ViewPort.get().resetTurnInertia();
        recoil.reset();
        WALK_SWAY.reset();
        shots.dropOverlay();
        scheduler.equip();
        altScheduler.equip();
        mainTrigger.reset();
        altTrigger.reset();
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
        while (GunKeys.ZOOM.consumeClick()) {
            ViewPort.get().cycleScope(1);
        }
        keyLogic.begin(def, s, anim.action(now), blocked, now, new PlayerFacts(p));
        Underbarrel.Armed armed = keyLogic.armed();
        GunDef w = armed.def();
        int wheel = MagSelect.takePick();
        if (MagSelect.takeRound() != null) {
            reloadDecision(p, armed, keyLogic.roundPick(), now);
        } else if (wheel == MagSelect.BARREL) {
            barrel(p, def, now);
        } else {
            reloadDecision(p, armed, keyLogic.wheelPick(wheel), now);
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
            barrel(p, def, now);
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
            if (!KeyClaims.taken(GunKeys.MODE) && keyLogic.mode()) {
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
        if (keyLogic.cycle(cycleClicked, autoCycle, manualCharge)) {
            GunAction action = keyLogic.cycleClip();
            if (armed.under()) {
                underPlay(action, now);
            } else {
                anim.play(action, now);
            }
            cues(p, w, armed.state().chamber().orElse(null));
            send(keyLogic.cycleKind());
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
            if (!KeyClaims.taken(GunKeys.SENSOR)) {
                SightControl.sensor(def, s, now);
            }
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
        while (GunKeys.GRIP.consumeClick()) {
            if (Recoil.oneHandAllowed(def)) {
                PacketDistributor.sendToServer(new GunTune(GunTune.Op.GRIP, List.of(), s.oneHand() ? 0 : 1, 0));
            } else {
                p.displayClientMessage(Component.translatable("mineassault.refusal.two_handed"), true);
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
        boolean check = false;
        while (GunKeys.MAG_CHECK.consumeClick()) {
            check |= !KeyClaims.taken(GunKeys.MAG_CHECK);
        }
        if (check) {
            switch (keyLogic.magCheck()) {
                case CLIP -> {
                    anim.play(GunAction.MAG_CHECK, now);
                    cues(p, def);
                }
                case READOUT -> hudUntil = now + HUD_SHOW_S;
                case NONE -> {
                }
            }
        }
    }

    private static void reloadDecision(LocalPlayer p, Underbarrel.Armed armed, @Nullable KeyLogic.ReloadDecision d,
                                       float now) {
        GunDef w = armed.def();
        switch (d) {
            case null -> {
            }
            case KeyLogic.Start(ActionAdmission.StopLoad x) -> {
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
            case KeyLogic.Start(ActionAdmission.Clip c) -> {
                magSwap.seatsNone();
                if (armed.under()) {
                    underPlay(c.clip(), now);
                } else {
                    anim.play(c.clip(), now);
                }
                cues(p, w);
                send(GunActions.Kind.RELOAD);
                hudUntil = now + HUD_SHOW_S;
            }
            case KeyLogic.Start r -> startReload(p, armed, r.plan(), now);
            case KeyLogic.OpenWheel x -> {
                if (MagSelect.open(p, armed)) {
                    keyLogic.spend();
                }
            }
        }
    }

    private static void barrel(LocalPlayer p, GunDef def, float now) {
        if (keyLogic.barrel()) {
            anim.play(GunAction.BARREL_CHANGE, now);
            cues(p, def);
            send(GunActions.Kind.BARREL);
            hudUntil = now + HUD_SHOW_S;
        }
    }

    private static void hold(LocalPlayer p, GunDef def, @Nullable ActionAdmission.Job h, float now) {
        if (h != null) {
            anim.hold(GunAction.SERVICE, now, h.ticks() / 20F);
            cues(p, def);
            send(h.kind());
        }
    }

    private static void startReload(LocalPlayer p, Underbarrel.Armed armed, ActionAdmission.Plan plan, float now) {
        GunDef def = armed.def();
        GunState s = armed.state();
        int slot = -1;
        magSwap.seatsNone();
        switch (plan) {
            case ActionAdmission.Quick q -> anim.play(GunAction.RELOAD_QUICK, now);
            case ActionAdmission.Load l -> {
                if (armed.under()) {
                    underAnim.load(l.loops(), l.chamber(), now);
                    anim.mirror(underAnim, now);
                } else {
                    anim.load(l.loops(), l.chamber(), now);
                }
            }
            case ActionAdmission.Swap sw -> {
                slot = sw.slot();
                MagContents in = sw.incoming().contents();
                MagIncoming incoming = new MagIncoming(sw.incoming().def(), in.total(), in.isEmpty() ? null : in.top());
                magSwap.swap(s.mag().orElse(null), armed.under(), now, incoming);
                anim.sequence(GunActions.magazineSteps(def, s, incoming.rounds(), GunActions.seatedBoxed(s),
                        incoming.def().display().model() != null, manualCharge), now);
            }
            case ActionAdmission.Cell c -> {
                slot = c.slot();
                anim.sequence(List.of(GunLogic.tactical(def, s) ? GunAction.RELOAD_TACTICAL : GunAction.RELOAD_EMPTY),
                        now);
            }
            default -> throw new IllegalArgumentException("not a reload: " + plan);
        }
        hudUntil = now + HUD_SHOW_S;
        cues(p, def);
        send(GunActions.Kind.RELOAD, slot, MagSelect.preferred(def));
    }

    private static final class PlayerFacts extends ActionAdmission.PlayerFacts implements KeyLogic.Facts {
        private final LocalPlayer local;

        PlayerFacts(LocalPlayer p) {
            super(p);
            local = p;
        }

        @Override
        public boolean magChoosable(Underbarrel.Armed armed) {
            return MagSelect.choosable(local, armed);
        }

        @Override
        public boolean underMotions() {
            return anim.underMotions();
        }
    }

    private static void send(GunActions.Kind k) {
        send(k, -1);
    }

    private static void send(GunActions.Kind k, int magSlot) {
        send(k, magSlot, null);
    }

    private static void send(GunActions.Kind k, int magSlot, @Nullable ResourceLocation round) {
        PacketDistributor.sendToServer(new GunCommand(k, magSlot, Optional.ofNullable(round)));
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
        GunState s = held == null ? null : state(p.getMainHandItem());
        float exo = (float) Exo.swayMul(p);
        aim.exoSway = exo * (s == null ? 1 : Recoil.oneHand(held.def(), s, !p.getOffhandItem().isEmpty()).sway());
        aim.gun = s == null ? 1 : Sway.gun(Sway.gun(aim.tuning, (float) Weights.gun(held.def(), s),
                held.def().swayLeverM()), exo);
    }

    private static float deadzoneRadius() {
        return Deadzone.radius(ClientConfig.DEADZONE.get().floatValue(), ServerConfig.DEADZONE_CAP.get().floatValue());
    }

    /** Mouse turn with a gun: zoom-scaled, through the deadzone; seated bipod => swing about it. */
    public static void turn(LocalPlayer p, double yRot, double xRot, Operation<Void> op) {
        if (held == null) {
            op.call(p, yRot, xRot);
            return;
        }
        float pt = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        float z = ScopeMath.turnZoom(zoom(pt), ViewPort.get().scopeMagnification(), Ease.smooth(ads(pt)),
                ViewPort.get().scopeShown());
        float r = deadzoneRadius();
        float dYaw = (float) yRot * TURN_DEG / z;
        float dPitch = (float) xRot * TURN_DEG / z;
        // The inertial layer samples the full zoom-scaled input independently of Deadzone's camera split.
        ViewPort.get().turnInput(dYaw, dPitch, System.nanoTime());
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
