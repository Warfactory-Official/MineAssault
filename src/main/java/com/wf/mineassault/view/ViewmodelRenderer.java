package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.wf.ahf.client.body.FirstPersonBody;
import com.wf.ahf.stance.AhfStance;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.fire.ShotRules;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.gun.OffHand;
import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.fx.client.LaserRender;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.fx.client.WeaponLights;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.gun.client.MagSelect;
import com.wf.mineassault.gun.client.GunFrame;
import com.wf.mineassault.gun.client.BipodSurface;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.RigNode;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.mineassault.pack.def.*;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.cam.api.client.FeedPass;
import com.wf.wflib.nvg.api.client.NvgClient;
import com.wf.wflib.nvg.api.client.NvgHand;
import com.wf.wflib.sight.api.client.SightAlign;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import org.joml.*;

import java.lang.Math;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * First-person gun: {@link RenderHandEvent} main hand cancelled, gun submitted to GemRender's HAND pass (flushed at
 * the tail of {@code renderHandsWithItems}), player arms solved onto the grips ({@link ArmViewPose}). One metric weapon pose
 * ({@link WeaponPose}) per frame, hand projection = world FOV with its own planes ({@link WeaponPose#handProjection},
 * world bob kept); shots leave its muzzle ({@link #shotOrigin}).
 */
public final class ViewmodelRenderer {
    /**
     * Wall: pull back along the gun axis up to {@link #PULL_MAX} m, then low / high ready over {@link #READY_SPAN} m more
     * (critically damped, {@link #READY_OMEGA} rad/s).
     */
    static final float PULL_MAX = 0.15F, READY_SPAN = 0.15F, READY_OMEGA = 18, WALL_MARGIN = 0.04F, WALL_TAU_S = 0.05F;

    /**
     * Pistol hold: no palm to wrap the grip => folded elbows read broken; arm kept this near straight (fraction of its
     * length), shoulder moved back instead. Not anatomical; reads right in view. Lowered by the recoil kick's
     * rearward travel => elbows absorb the kick, shoulder stays.
     */
    static final float PISTOL_REACH = 0.92F;
    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    private static final GunAnimator.Sample UNDER_SAMPLE = new GunAnimator.Sample();
    private static final GunDrawState DRAW_STATE = new GunDrawState();
    private static final Matrix4f UNDER_NODE = new Matrix4f();
    /** Harness toggle: false => bipod layer off (legs drawn = on/off pixel diff). */
    static boolean bipodLayer = true;
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector4f P = new Vector4f();
    private static final Matrix4f ARM_VIEW = new Matrix4f();
    private static final Quaternionf ARM_DRAWN_ROTATION = new Quaternionf();
    /** Solved first-person arms this frame, base view space m; [right, left]. */
    private static final ArmGoals GOALS = new ArmGoals();
    public static final Vector3f[] ARM_SHOULDER = GOALS.shoulder;
    public static final Vector3f[] ARM_ELBOW = {new Vector3f(), new Vector3f()};
    static final Vector3f[] ARM_WRIST = GOALS.wrist;
    private static final Matrix4f ARM_UPPER = new Matrix4f(), ARM_LOWER = new Matrix4f();
    private static final ArmViewPose.Bend[] ARM_BEND = {new ArmViewPose.Bend(), new ArmViewPose.Bend()};
    private static long armSolvedAt;
    /** Arms last solved swapped ({@link ShoulderSwap}): change => each arm takes the other's bend + twist, mirrored. */
    private static boolean armsSwapped;
    // Sprint carry pivot ({@link #runPivot}) + scratch.
    private static final Vector3f RUN_PIVOT_VIEW = new Vector3f();
    private static final WeaponPose PIVOT_POSE = new WeaponPose();
    private static final Matrix4f RUN_HIP = new Matrix4f(), RUN_GRIP = new Matrix4f();
    private static final Vector3f RUN_WRIST = new Vector3f(), RUN_SHOULDER = new Vector3f(), RUN_NONE = new Vector3f(),
            RUN_HINT = new Vector3f();
    private static final Matrix4f RUN_VIEW = new Matrix4f();
    private static final Quaternionf RUN_HAND = new Quaternionf(), RUN_STILL = new Quaternionf();
    private static final float[] OFFSET = new float[2];
    private static final Matrix4f HANDLING_MAG_POSE = new Matrix4f();
    private static final Matrix4f HANDLING_IDENTITY = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();
    private static final HandlingInertia HANDLING = new HandlingInertia();
    private static final PortPresentation.Follow PRESENT = new PortPresentation.Follow();
    private static final PortPresentation.Offset PRESENT_TARGET = new PortPresentation.Offset(),
            PRESENT_DRAWN = new PortPresentation.Offset();
    private static final WeaponPose PRESENT_POSE = new WeaponPose();
    private static final Matrix4f PRESENT_HIP = new Matrix4f();
    private static final Vector3f[] PRESENT_SHOULDERS = {new Vector3f(), new Vector3f()};
    private static final Vector3f BODY_SHOULDER = new Vector3f();
    private static final PortPresentation.Offset PRESENT_SOLVED = new PortPresentation.Offset();
    private static final Vector3f PORT = new Vector3f();
    private static final Quaternionf PRESENTED = new Quaternionf();
    private static final TurnInertia TURN_INERTIA = new TurnInertia();
    private static volatile float serverTurnInertiaMultiplier = 1.0F;
    private static final Vector2f TURN_LAG = new Vector2f();
    private static final Vector3f HANDLING_PIVOT_MODEL = new Vector3f();
    private static final Vector3f HANDLING_PIVOT_METERS = new Vector3f();
    private static final float[] SHAKE_DEG = new float[3];
    private static final float[] FOLLOW_DEG = new float[2];
    /** View-space camera shake of the last drawn hand frame ({@code parts.camera}); frame counter it was set in. */
    private static final Quaternionf SHAKE = new Quaternionf();
    private static final Quaternionf Q = new Quaternionf();
    private static final BeltView BELT = new BeltView();
    private static final Jiggle.State JIGGLE = new Jiggle.State();
    private static final Matrix4f BELT_CLIP = new Matrix4f();
    private static final Quaternionf R = new Quaternionf();
    private static final Quaternionf IDENTITY = new Quaternionf();
    private static final Vector3f EULER = new Vector3f();
    private static long frame;
    private static long shakeFrame = -2;
    @Nullable
    private static Map<Slot, Mount> fitted;
    @Nullable
    private static GunRig fittedRig;
    private static PlacementNodes placed = PlacementNodes.NONE;
    private static final MountRender.Aims AIMS = new MountRender.Aims();
    /** {@link #AIMS} on {@link GunRig#reference}: alignment (animations move the gun off it). */
    private static final MountRender.Aims REF_AIMS = new MountRender.Aims();
    private static final Matrix4f NVG_VIEW = new Matrix4f();
    private static final SightAlign ALIGN = new SightAlign();
    /** This frame's {@link GunRig#reference} / {@link GunRig#referenceEmpty}, by the animator's base. */
    private static Matrix4f[] reference;
    private static final Matrix4f[] FRAME = {new Matrix4f(), new Matrix4f()};
    private static final boolean[] AIM = new boolean[2];
    private static final float[] CANT = new float[2];

    // Weapon pose inputs ({@link #prepare}): full-ADS placement, its butt, pocket; def + frame prepared for.
    private static final Matrix4f ALIGNED = new Matrix4f();
    private static final Matrix4f P_ADS = new Matrix4f();
    private static final Vector3f BUTT_ADS = new Vector3f();
    private static final Vector3f HIP_GRIP_ADS = new Vector3f();
    private static final Matrix4f MUZZLE_FRAME = new Matrix4f();
    private static boolean pistolHold;
    private static boolean gripSeated;
    private static String hipGripSource = "rear fallback";
    private static final Vector3f POCKET = new Vector3f();
    private static final Vector3f HIP_OFFSET = new Vector3f();
    /** Active sight's line-of-sight clearance, m. */
    private static float clearActive = Float.POSITIVE_INFINITY;
    /** Full-ADS hand near plane of the prepared gun, m (0 none). */
    private static float adsCut;
    /** {@link #CLEAR} rows by {@code (rig, reference, attachments, sight, harness FOV)}. */
    private static final Map<List<Object>, float[]> CLEARANCE = new HashMap<>();
    private static final SightClearance SIGHT_CLEARANCE = new SightClearance();
    private static final Matrix4f RAW = new Matrix4f();
    /**
     * {@link SightClearance} row of the active sight {@code {clearance m (-1 none), tube tris, tris, cut, -, -, ADS cut m
     * (0 none), behind m (-1 none)}}; cut only while {@link ViewObserver#barrelSampling} (harness).
     */
    public static final float[] CLEAR = new float[8];
    /** Line-of-sight blocker search depth from the eye, m. */
    private static final float BLOCK_NEAR = 0.05F;
    private static final int[] NO_HIDE = new int[0];
    private static final Matrix4f HAND_PROJ = new Matrix4f();
    /** Level projection of this frame (hurt, bob, nausea, zoom in it); frame it was captured in. */
    private static final Matrix4f WORLD_PROJ = new Matrix4f();
    private static long worldProjFrame = -1;
    private static final Vector4f WORLD_POINT = new Vector4f();
    @Nullable
    private static GunDef preparedDef;
    private static long preparedFrame = -1;
    private static final WeaponPose SHOT_POSE = new WeaponPose(), SHOT_REST_POSE = new WeaponPose();
    private static final Matrix4f SHOT_REST = new Matrix4f(), SHOT_PLANE = new Matrix4f();
    /** This frame's weapon pose, gun model -> view space, metres (unscaled). */
    private static final Matrix4f XS = new Matrix4f();
    private static final Matrix4f REST_MUZZLE = new Matrix4f(), POSED_MUZZLE = new Matrix4f();
    /** Own drawn barrel off the aim, deg {@code {right, up}}, and its muzzle ({@link #POSED_MUZZLE}); gun, frame of it. */
    private static final float[] TURN = new float[2];
    @Nullable
    private static GunDef turnDef;
    /** Not the last frame (third person, hidden hand) => shots take the procedural pose alone. */
    private static long turnFrame = -1;
    /** {@link com.wf.mineassault.gun.client.ViewPort#shotTurn}. */
    static final float[] SHOT_TURN = new float[2];
    private static final Matrix4f INV = new Matrix4f();
    /** Frame offset rotation: total (barrel), sway + deadzone (about the butt), recoil lead (about the eye). */
    private static final Quaternionf QA = new Quaternionf();
    private static final Quaternionf QR = new Quaternionf();
    private static final float[] LEAD = new float[2];
    private static final Quaternionf QS = new Quaternionf();
    private static final Quaternionf QZ = new Quaternionf();
    private static final Matrix4f LASER_BASE = new Matrix4f(), LASER_AT = new Matrix4f();
    /** Frame state for the visitors below: a combined unit's laser follows the gun's light mode. */
    private static GunState laserState;
    private static final MountRender.Visitor LASERS = (a, path, model, rest, frame) -> {
        if (WeaponLight.laserShows(a.laser() != null, a.flashlight() != null, laserState)) {
            LaserRender.emit(a.semanticRig(), rest, LASER_AT.set(LASER_BASE).mul(frame), a.laser(), true, null);
        }
    };
    private static final MountRender.Visitor FLASHLIGHTS = (a, path, model, rest, frame) -> {
        if (a.flashlight() != null) {
            WeaponLights.view(a.semanticRig(), rest, LASER_AT.set(LASER_BASE).mul(frame), a.flashlight());
        }
    };
    private static final Matrix4f SCREEN_BASE = new Matrix4f(), SCREEN_AT = new Matrix4f();
    private static final MountRender.Visitor SCREENS = (a, path, model, rest, frame) ->
            RangeReadout.screen(a, path, SCREEN_AT.set(SCREEN_BASE).mul(frame));
    private static final Vector3f V = new Vector3f();
    private static final Vector3f W = new Vector3f();
    /** Pose stack after the vanilla lag undo: {@code frustum^-1 * hurt * bob}. */
    private static final Matrix4f BASE = new Matrix4f();
    private static final HandFrame HAND = new HandFrame(VIEW, BASE, P_ADS, BUTT_ADS, HIP_GRIP_ADS, RUN_PIVOT_VIEW, POCKET,
            OFFSET, LEAD);
    private static final HandFrame.In HAND_IN = new HandFrame.In();
    private static final Matrix4f BASE_INVERSE = HAND.baseInverse;
    private static final WeaponPose POSE = HAND.pose;
    private static final Matrix4f X = HAND.x;
    private static final Quaternionf QOFF = HAND.qOff;
    private static final Vector3f SWAY = HAND.sway, KICK = HAND.kick;
    /** Wall ready weight (blocks shots; drawn {@link HandFrame#ready} fades under action clips) + rate, 1/s; frame {@link #wall} last ran. */
    private static float wallReady, wallReadyRate;
    private static long wallFrame = -1;
    private static long wallNanos;
    /** Crosshair zeroing: launch minus aim {@code {pitch, yaw}} deg, for {@link #crossState} near {@link #CROSS_AIM}. */
    private static final float[] CROSS_ZERO = new float[2];
    private static final float[] CROSS_AIM = {Float.NaN, Float.NaN};
    @Nullable
    private static GunState crossState;
    /** Crosshair zeroing reused within this aim change, deg, and muzzle move (eye -> muzzle, world), m. */
    static final float CROSS_REZERO_DEG = 0.5F, CROSS_REZERO_M = 0.005F;
    private static final Vector3f CROSS_ORIGIN = new Vector3f();

    /**
     * This frame's view-space muzzle socket (shot pose: no view-only turn inertia; metres, unscaled);
     * valid while {@link #muzzleValid}.
     */
    public static final Matrix4f MUZZLE = new Matrix4f();
    /** Drawn gun, model -> unscaled view (pose + turn inertia): effects follow the visible gun. */
    private static final Matrix4f DRAWN_X = new Matrix4f();
    private static final Matrix4f MUZZLE_DRAWN = new Matrix4f();
    private static final Matrix4f INV_X = new Matrix4f();
    /** World / hand projection FOV, degrees, this frame (equal: hand pass on the world projection). */
    private static float worldFov = 70;
    private static float handFov = 70;
    /** Harness: barrel ray vanishing point (crosshair), window px {@code {x, y, valid}}. */
    public static final float[] CROSS = new float[3];
    /** Harness: butt / muzzle of this frame's pose, view space m; window px {@code {x, y}}. */
    public static final Vector3f BUTT_VIEW = new Vector3f();
    public static final Vector3f MUZZLE_VIEW = new Vector3f();
    public static final float[] BUTT_PX = new float[2];
    public static final float[] MUZZLE_PX = new float[2];
    /** Harness ({@link ViewObserver#barrelSampling}): muzzle as rasterized (submitted matrix), window px. */
    public static final float[] MUZZLE_DRAWN_PX = new float[2];
    private static boolean muzzleValid;
    public static final float BEHIND = -1e6F;

    private ViewmodelRenderer() {
    }

    /**
     * Hand event is skipped in third person, F1, sleeping => muzzle cleared per frame, set only by a drawn hand; wall
     * state dropped after a frame without one.
     */
    public static void onFrame(RenderFrameEvent.Pre e) {
        ItemIcons.bake();
        ViewObservers.get().frameBegin();
        MountRender.animate(null, null);
        muzzleValid = false;
        CROSS[2] = 0;
        if (wallFrame != frame) {
            HAND.pull = HAND.ready = 0;
            wallReady = wallReadyRate = 0;
        }
        frame++;
    }

    @Nullable
    public static BeltChain beltChain() {
        return BELT.chain();
    }

    /**
     * Port presentation of this frame -> {@code in}: the running action's {@link PortPresentation.Plan} on the plain hip
     * pose at the configured FOV, eased, then faded by {@code hold} ({@link PortPresentation#hold}; immediate, so the
     * sight picture is never off).
     */
    private static void present(GunRig rig, GunAnimator anim, GunAnimator.Sample sample, int holder, float now,
                                float hold, HandFrame.In in) {
        float strength = (float) (double) ClientConfig.PORT_PRESENTATION.get();
        boolean firing = GunAnimator.firing(sample.action) || sample.fireClip != null;
        PRESENT_TARGET.zero();
        PortPresentation.Plan plan = strength <= 0 || firing || sample.action == null || anim.underMotions() ? null
                : rig.presentation(sample.action);
        if (plan != null) {
            float w = plan.timeline().weight(sample.actionElapsed + PortPresentation.Follow.TRAIL);
            if (w > 0) {
                PRESENT_POSE.pose(P_ADS, BUTT_ADS, gripSeated ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, 0, 0, 0, 0,
                        HandFrame.NO_SWAY, HandFrame.NO_TURN, HandFrame.NO_TURN, rig.buttNode >= 0, PRESENT_HIP);
                for (int side = 0; side < 2; side++) {
                    if (pistolHold) ArmViewPose.shoulder(side == 1, PRESENT_SHOULDERS[side]);
                    else ArmViewPose.stance(side == 1, 0, PRESENT_SHOULDERS[side]);
                }
                Minecraft mc = Minecraft.getInstance();
                float tanY = (float) Math.tan(ViewmodelMath.rad(mc.options.fov().get()) / 2);
                plan.solve(PRESENT_HIP, new PortPresentation.Stance(PRESENT_SHOULDERS, pistolHold ? PISTOL_REACH : 0,
                        rig.def.pose().arms(), tanY * mc.getWindow().getWidth() / mc.getWindow().getHeight(), tanY),
                        PRESENT_SOLVED);
                PRESENT_TARGET.set(PRESENT_SOLVED).mul(w * strength);
            }
        }
        PortPresentation.Offset shown = PRESENT.step(rig, holder, now, PRESENT_TARGET, firing);
        in.present = null;
        if (rig.chamber != null && hold > 0 && !shown.none()) {
            in.present = PRESENT_DRAWN.set(shown).mul(hold);
            in.port = rig.palette[rig.chamber.seat].getTranslation(PORT);
        }
    }

    /**
     * {@code parts.camera}: node rotation (model space, MW global) relative to its rest, slerped by {@code scale} from
     * identity, into view space through the drawn gun's rotation; applied to the next camera (MW: absolute rotation,
     * turns the view by it and counter-rotates the gun; its translation = MW ADS framing, dropped).
     */
    private static void camera(GunRig rig, Matrix4f m) {
        if (rig.camera < 0) {
            return;
        }
        rig.palette[rig.camera].getNormalizedRotation(Q).mul(rig.cameraRestInv);
        IDENTITY.identity().slerp(Q, rig.def.parts().camera().scale(), Q);
        m.getUnnormalizedRotation(R).normalize();
        // the clip's camera follows the gun as animated, not as presented
        R.premul(HAND.presented.conjugate(PRESENTED));
        SHAKE.set(R).mul(Q).mul(R.conjugate());
        shakeFrame = frame;
    }

    /** Previous hand frame's camera shake, degrees {@code {yaw, pitch, roll}} taken off the camera; false => none. */
    static boolean shake(float[] out) {
        if (shakeFrame < frame - 1) {
            return false;
        }
        SHAKE.getEulerAnglesYXZ(EULER);
        out[0] = (float) Math.toDegrees(EULER.y);
        out[1] = (float) Math.toDegrees(EULER.x);
        out[2] = (float) Math.toDegrees(EULER.z);
        return true;
    }

    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles e) {
        if (SpectateView.target() == null && Minecraft.getInstance().options.getCameraType().isFirstPerson()) {
            LocalGun.sightFollow((float) e.getPartialTick(), FOLLOW_DEG);
            e.setYaw(e.getYaw() + FOLLOW_DEG[0]);
            e.setPitch(e.getPitch() + FOLLOW_DEG[1] - LocalGun.punch((float) e.getPartialTick()));
            e.setRoll(e.getRoll() + LocalGun.shake((float) e.getPartialTick()));
        }
        if (shake(SHAKE_DEG)) {
            e.setYaw(e.getYaw() - SHAKE_DEG[0]);
            e.setPitch(e.getPitch() - SHAKE_DEG[1]);
            e.setRoll(e.getRoll() - SHAKE_DEG[2]);
        }
    }

    public static void onRenderHand(RenderHandEvent e) {
        if (SpectateView.target() != null) {
            // Not the local player's hand: the spectated player's gun is drawn by drawSpectated; hide vanilla's.
            e.setCanceled(true);
            return;
        }
        if (draw(e.getHand(), e.getPoseStack(), e.getPartialTick(), e.getPackedLight())) {
            e.setCanceled(true);
        }
    }

    /**
     * The spectated player's gun, in place of the hand pass vanilla skips for a spectator and Flashback replaces with its
     * own (neither posts {@link RenderHandEvent}). Called by {@code GameRenderer.renderItemInHand} after its hand pass.
     */
    public static void drawSpectated(PoseStack poseStack, float pt) {
        AbstractClientPlayer target = SpectateView.target();
        if (target != null) {
            draw(InteractionHand.MAIN_HAND, poseStack, pt,
                    Minecraft.getInstance().getEntityRenderDispatcher().getPackedLightCoords(target, pt));
            // GemRender flushes its HAND pass at the tail of renderHandsWithItems, which Flashback cancels.
            DirectRenderer.flushHand();
        }
    }

    /** One hand pass; true when the gun is ours to draw (vanilla's hand is then cancelled). */
    private static boolean draw(InteractionHand hand, PoseStack poseStack, float pt, int light) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer local = mc.player;
        // A spectator's camera sits on another player: that player's gun, from the events and state they replicate.
        AbstractClientPlayer p = SpectateView.target() != null ? SpectateView.target() : local;
        GunFrame f = p == null ? null : p == local ? LocalGun.frame(pt, local) : SpectateView.INSTANCE.frame(pt, p);
        if (f == null) {
            return false;
        }
        GunItem held = f.held();
        // Hotbar change between ticks: the equipped slot keeps drawing until LocalGun's tick starts the takedown.
        ItemStack stack = f.stack();
        boolean draw = stack.getItem() == held;
        if (!draw && !(p.getMainHandItem().getItem() instanceof GunItem)) {
            return false;
        }
        if (hand == InteractionHand.OFF_HAND || !draw) {
            return true;
        }
        GunDef def = held.def();
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = f.animator();
        if (rig == null || anim == null) {
            return true;
        }
        long t0 = System.nanoTime();
        float now = f.now();
        float ads = Ease.smooth(f.ads());
        float sprint = Ease.smooth(f.sprint());
        GunState s = f.state();

        anim.stride(f.stride());
        anim.sample(now, ads, SAMPLE);
        anim.layers(bipodLayer ? Ease.smooth(f.bipod()) : 0, f.selector(), sprint,
                f.triggerHeld(), LocalGun.altTriggerHeld(), now, SAMPLE);
        if (s.attachments() != fitted || rig != fittedRig) {
            fitted = s.attachments();
            fittedRig = rig;
            placed = PlacementNodes.of(def, s, rig.table);
        }
        long p0 = System.nanoTime();
        GunDrawState.Feed feed = new GunDrawState.Feed(f::incoming, f.unloadPending(), f.swapPending(), false,
                (weapon, state) -> GunActions.nextRound(p, weapon, MagSelect.preferred(weapon)), p.getId());
        DRAW_STATE.assemble(def, s, rig, SAMPLE, placed, feed);
        long parts = System.nanoTime() - p0;
        MagDraw md = DRAW_STATE.magDraw();
        MagRig magRig = DRAW_STATE.magRig();
        boolean armed = OffHand.busy(p);
        float raised = armed ? OffHandView.raise(p) : 0;
        float shoulder = armed ? 0 : AhfStance.shoulder(p, pt);
        boolean leftArms = ShoulderSwap.left(shoulder);
        rig.mirrorMotion(leftArms, false, SAMPLE);
        DRAW_STATE.seat(def, rig);
        float hinge = SightControl.hinge(s, now);
        GunAnimator underAnimator = f.underAnimator();
        DRAW_STATE.poseUnder(def, s, rig, SAMPLE, underAnimator, UNDER_SAMPLE, now, aperture,
                underAnimator == null ? null : underAnimator.action(now), true, feed.rounds());
        if (DRAW_STATE.underPath() != null) {
            MountRender.animate(DRAW_STATE.underPath(), DRAW_STATE.underPalette());
        }
        MountRender.draw(def, s, hinge, rig.palette, null, 0, 0, DirectPass.HAND, AIMS);
        prepare(def, s, rig, anim, now);
        ironsObstructed(def, s, rig);

        Matrix4f stack0 = VIEW.set(poseStack.last().pose());
        if (p == local) {
            counterVanilla(local, pt, stack0);
        }
        BASE.set(stack0);
        Camera cam = mc.gameRenderer.getMainCamera();
        System.arraycopy(f.offset(), 0, OFFSET, 0, 2);
        System.arraycopy(f.lead(), 0, LEAD, 0, 2);
        HandFrame.In in = HAND_IN;
        in.sample = SAMPLE;
        in.sprintDriven = def.sprint().driven();
        in.now = now;
        in.ads = ads;
        in.sprint = sprint;
        in.shoulder = shoulder;
        in.stanceFactor = f.stanceFactor();
        in.kickRoll = f.kickRoll();
        in.kickTilt = f.kickTilt();
        in.handFov = handFov;
        in.adsCut = adsCut;
        in.drawProgress = anim.drawProgress(now);
        in.bobView = mc.options.bobView().get();
        in.gripSeated = gripSeated;
        in.anchored = rig.buttNode >= 0;
        in.walk = p.walkDist + (p.walkDist - p.walkDistO) * pt;
        in.bob = Mth.lerp(pt, p.oBob, p.bob);
        in.stressHz = ViewObservers.get().stressHz();
        in.camYaw = cam.getYRot();
        in.camPitch = cam.getXRot();
        in.camRoll = cam.getRoll();
        in.viewYaw = p.getViewYRot(pt);
        in.viewPitch = p.getViewXRot(pt);
        in.stanceRoll = AhfStance.cameraRoll(p, pt);
        in.kick = f.kick();
        in.walkShift = SHIFT.set(f.walkShift()).add(OffHandView.GUN_ASIDE * raised, 0, 0);
        in.bore = rig.bore();
        in.turnPivot = turnLag(def, s, rig, md, magRig);
        in.turnLag = TURN_LAG;
        LEAD_DROP.set(def, s, rig, magRig, hinge);
        in.leadDrop = LEAD_DROP;
        present(rig, anim, SAMPLE, p.getId(), now,
                PortPresentation.hold(ads, sprint, bipodLayer ? Ease.smooth(f.bipod()) : 0), in);
        long w0 = System.nanoTime();
        WALL.set(p, cam, def, s, sprint, w0);
        HAND.decide(in, WALL);
        Matrix4f m = VIEW;
        ViewObservers.get().handNear(HAND.handNear);
        var win = mc.getWindow();
        WeaponPose.handProjection(handFov, (float) win.getWidth() / win.getHeight(), HAND.handNear, HAND_PROJ);
        Matrix4f armGun = HAND.armGun;
        touch(f, def, s, rig, now, pt, armGun);
        rig.resolveArmTargets(ARM_VIEW.set(BASE_INVERSE).mul(armGun), SAMPLE);
        helping = p == local && helpGoal(local, pt, HELP) ? HelpingHands.weight(local, pt) : 0;
        supportOff((armed || s != null && s.oneHand() && Recoil.oneHandAllowed(def)) && anim.action(now) == null);
        offHand = armed ? p.getOffhandItem() : ItemStack.EMPTY;
        offHandUp = raised;
        solveArms(rig, armGun, m, ads, leftArms);
        if (mc.level != null) {
            ViewObservers.get().gunFrame(def, s, rig, SAMPLE, stack, mc.level, ads, sprint, HAND.pull, HAND.ready, worldFov,
                    cam.getYRot(), cam.getXRot(), cam.getRoll(), win.getWidth(), win.getHeight(), P_ADS, X, BASE, m,
                    POCKET, HIP_GRIP_ADS, hipGripSource,
                    pistolHold, CLEAR, f.unloadPending());
        }
        RenderSystem.setProjectionMatrix(HAND_PROJ, VertexSorting.DISTANCE_TO_ORIGIN);
        DRAWN_X.set(BASE).invertAffine().mul(m);
        ViewObserver view = ViewObservers.get();
        view.pose(pistolHold, hipGripSource, POCKET, POSE.pivot, POSE.butt, BASE, DRAW.set(m).mul(X.invertAffine(INV_X)));
        view.nodes("gun", rig.table, rig.semantic, rig.palette, m);
        view.handTargets(rig.palette, m, rig.playerArmMotionTargetSlot(0), rig.playerArmMotionTargetSlot(1));
        long pose = System.nanoTime() - w0;

        Jiggle.apply(rig, JIGGLE, m, cam, BELT);
        DirectRenderer.submitPalette(ItemExtensions.appearance(stack.getItem()).skinned(stack, rig.model), rig.palette,
                rig.morphs, m, light, OverlayTexture.NO_OVERLAY, view.tint(ViewObserver.Part.GUN), DirectPass.HAND, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        SightFocusFx.gun(def, s, rig, m, rig.palette, ads);
        GunAction action = anim.action(now);
        for (GunDrawObservers o : GunDrawObservers.OBSERVERS.values()) {
            o.drawn(p, def, true, m, role -> rig.roleSlot(role) < 0 ? null : rig.palette[rig.roleSlot(role)],
                    action, action == null ? 0 : now - anim.actionStartS());
        }
        DRAW_STATE.drawHeldRounds(rig, m, light, DirectPass.HAND);
        DRAW_STATE.drawChamber(rig, m, light, DirectPass.HAND);
        if (DRAW_STATE.letGo(rig, TIP)) {
            MuzzleFx.rode(p.getId(), def.id(), toWorld(cam, DRAWN_X.transformPosition(TIP)));
        }
        p0 = System.nanoTime();
        DRAW_STATE.drawDrop(m, light, OverlayTexture.NO_OVERLAY, view.tint(ViewObserver.Part.REST), DirectPass.HAND);
        Matrix4f magDrawn = DRAW_STATE.drawMag(m, light, OverlayTexture.NO_OVERLAY, view.tint(ViewObserver.Part.REST),
                DirectPass.HAND);
        if (magDrawn != null) {
            view.nodes("mag", magRig.model.layout().nodeTable(), magRig.semantic, magRig.palette, magDrawn);
        }
        int off = leftArms ? 0 : 1;
        BELT.arm(BASE, ARM_ELBOW[off], ARM_WRIST[off]);
        DRAW_STATE.drawBelt(BELT, def, s, rig, m, cam, now, light,
                BELT_CLIP.set(HAND_PROJ).mul(RenderSystem.getModelViewMatrix()),
                Mth.lerp(pt, p.yOld, p.getY()), DirectPass.HAND, true);
        camera(rig, m);
        long partsNs = parts + System.nanoTime() - p0;
        float deployed = bipodLayer ? Ease.smooth(f.bipod()) : 0;
        MountRender.deploy(deployed, bipodGround(p, cam, deployed));
        MountRender.draw(def, s, hinge, rig.palette, m, light, OverlayTexture.NO_OVERLAY, DirectPass.HAND, null);
        MountRender.deploy(0);
        DRAW_STATE.drawUnderRound(def, s, rig, m, light, DirectPass.HAND);
        if (WeaponLight.laserShows(def.parts().laser() != null, def.parts().flashlight() != null, s)) {
            LaserRender.emit(rig.semantic, rig.palette, HAND.aimed, def.parts().laser(), true, p);
        }
        laserState = s;
        // beams from the aimed gun: a presentation must not swing them off the crosshair
        LASER_BASE.set(HAND.aimed);
        MountRender.visit(def, s, hinge, rig.palette, LASERS);
        if (WeaponLight.shining(def, s)) {
            if (def.parts().flashlight() != null) {
                WeaponLights.view(rig.semantic, rig.palette, HAND.aimed, def.parts().flashlight());
            }
            MountRender.visit(def, s, hinge, rig.palette, FLASHLIGHTS);
        }
        SCREEN_BASE.set(RenderSystem.getModelViewMatrix()).mul(m);
        MountRender.visit(def, s, hinge, rig.palette, SCREENS);
        PipScope.hand(def, s, rig, m, now, AIMS);
        Reticle.hand(def, s, rig, m, AIMS, REF_AIMS, ads, handFov, now);
        muzzleFrame(def, s, rig.palette, MUZZLE_FRAME);
        MUZZLE.set(X).mul(MUZZLE_FRAME);
        MUZZLE_DRAWN.set(DRAWN_X).mul(MUZZLE_FRAME);
        muzzleValid = true;
        view.muzzleValid(true);
        if (view.barrelSampling()) {
            project(P.set(DRAW.set(m).mul(MUZZLE_FRAME).getTranslation(TIP), 1), MUZZLE_DRAWN_PX);
        }
        arms(p, BASE, light);
        if (!offHand.isEmpty()) {
            OffHandView.draw(p, offHand, BASE, offHandUp, Ease.smooth(supportOff), light);
        }
        BUTT_VIEW.set(POSE.butt);
        screen(BUTT_VIEW, BUTT_PX);
        drawnBarrel(def, s, V);
        if (p == local) {
            turn(local, pt, cam);
        }
        MUZZLE.getTranslation(MUZZLE_VIEW);
        screen(MUZZLE_VIEW, MUZZLE_PX);
        Vec3 muzzle = toWorld(cam, MUZZLE_DRAWN.getTranslation(TIP));
        int grab = rig.roleSlot(RigRole.BARREL_GRAB);
        if (grab >= 0 && HelpingHands.helped(p)) {
            HelpingHands.drawn(p, toWorld(cam, DRAW.set(DRAWN_X).mul(rig.palette[grab]).getTranslation(TIP)));
        }
        Vec3 eject = MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.EJECT)
                ? toWorld(cam, DRAW.set(DRAWN_X).mul(UNDER_NODE).getTranslation(TIP))
                : rig.eject < 0 ? null
                : toWorld(cam, DRAW.set(DRAWN_X).mul(rig.palette[rig.eject]).getTranslation(TIP));
        Vector3f out = cam.rotation().transform(DRAW.transformDirection(TIP.set(1, 0, 0)).normalize());
        Vector3f dir = cam.rotation().transform(W.set(V));
        MuzzleFx.drawn(p, def, s, muzzle, eject, new Vec3(dir.x, dir.y, dir.z), new Vec3(out.x, out.y, out.z), pt);
        long c0 = System.nanoTime();
        if (p == local) {
            crosshair(def, s, cam);
        } else {
            CROSS[2] = -1;
        }
        long poseNs = pose + System.nanoTime() - c0;
        if (muzzle != null) {
            view.muzzleDrawn(muzzle, cam.rotation().transform(W.set(V)));
        }
        MountRender.animate(null, null);
        view.handTimings(partsNs, poseNs, System.nanoTime() - t0);
        return true;
    }

    /** Seated bipod rest surface, world y, held through the stow; NaN => none. */
    private static double groundY = Double.NaN;
    private static final Vector4f GROUND = new Vector4f();
    private static final Vector3f UP = new Vector3f();
    private static final Quaternionf CAM_INVERSE = new Quaternionf();

    /** Rest surface, draw-pose space (BASE x view), + above; null => none. */
    @Nullable
    private static Vector4f bipodGround(Player p, Camera cam, float deployed) {
        double seat = BipodSurface.HOOK.get().y(p);
        groundY = !Double.isNaN(seat) ? seat : deployed > 0 ? groundY : Double.NaN;
        if (Double.isNaN(groundY)) {
            return null;
        }
        cam.rotation().conjugate(CAM_INVERSE).transform(UP.set(0, 1, 0));
        return BASE_INVERSE.transformTranspose(GROUND.set(UP, (float) (cam.getPosition().y - groundY)));
    }

    /** View-space point (metres, unscaled pose) -> world: {@code camera + rotation * p} (hurt / bob shared with the world). */
    static Vec3 toWorld(Camera cam, Vector3fc p) {
        Vector3f w = cam.rotation().transform(W.set(p));
        return cam.getPosition().add(w.x, w.y, w.z);
    }

    /** Barrel axis of pose {@code x}, view space, unit: {@code x P_ads^-1 (0, 0, -1)}. */
    private static Vector3f barrel(Matrix4fc x, Vector3f out) {
        return x.mul(P_ADS.invertAffine(INV), INV).transformDirection(out.set(0, 0, -1)).normalize();
    }

    /**
     * Barrel of the drawn gun, view space, unit: sight line of the reference pose carried by the posed muzzle
     * ({@link #MUZZLE_FRAME}).
     */
    private static Vector3f drawnBarrel(GunDef def, GunState s, Vector3f out) {
        muzzleFrame(def, s, reference, REST_MUZZLE);
        P_ADS.invertAffine(INV).transformDirection(out.set(0, 0, -1));
        REST_MUZZLE.invertAffine(INV).transformDirection(out);
        return DRAWN_X.transformDirection(MUZZLE_FRAME.transformDirection(out)).normalize();
    }

    /** {@link #V} off the local aim (view + {@link #OFFSET} + turn lag) -> {@link #TURN}. */
    private static void turn(LocalPlayer p, float pt, Camera cam) {
        ShotRules.turn(new Vec3(cam.rotation().transform(W.set(V))), p.getViewXRot(pt) + OFFSET[1] + TURN_LAG.y,
                p.getViewYRot(pt) + OFFSET[0] + TURN_LAG.x, TURN);
        POSED_MUZZLE.set(MUZZLE_FRAME);
        turnDef = preparedDef;
        turnFrame = frame;
    }

    /** View-space point -> window px through this frame's hand projection; {@link #BEHIND} at or behind the eye. */
    private static void screen(Vector3fc v, float[] out) {
        BASE.transform(P.set(v, 1));
        project(P, out);
    }

    /** Pose-stack-space point {@code p} (clobbered) -> window px; {@link #BEHIND} at or behind the eye. */
    private static void project(Vector4f p, float[] out) {
        RenderSystem.getModelViewMatrix().transform(p);
        RenderSystem.getProjectionMatrix().transform(p);
        var win = Minecraft.getInstance().getWindow();
        out[0] = p.w > 1e-6F ? (p.x / p.w + 1) / 2 * win.getWidth() : BEHIND;
        out[1] = p.w > 1e-6F ? (1 - p.y / p.w) / 2 * win.getHeight() : BEHIND;
        return;
    }

    /**
     * Crosshair = vanishing point of the barrel ray: this frame's barrel axis turned by the zeroing correction of the
     * next round (sight line -> launch direction, {@link LocalGun#zeroed}), through this frame's level projection
     * (camera bob + hurt tilt: the world's camera); behind the camera => hidden ({@code CROSS[2] = -1}).
     */
    private static void crosshair(GunDef def, GunState s, Camera cam) {
        cam.rotation().transform(W.set(V));
        float pitch = (float) Math.toDegrees(-Math.asin(Mth.clamp(W.y, -1, 1))),
                yaw = (float) Math.toDegrees(Math.atan2(-W.x, W.z));
        Vector3f o = muzzleValid ? cam.rotation().transform(W.set(MUZZLE_VIEW)) : null;
        if (s != crossState || !(Math.abs(pitch - CROSS_AIM[0]) <= CROSS_REZERO_DEG)
                || !(Math.abs(yaw - CROSS_AIM[1]) <= CROSS_REZERO_DEG)
                || o != null && !(CROSS_ORIGIN.distanceSquared(o) <= CROSS_REZERO_M * CROSS_REZERO_M)) {
            Vec3 z = LocalGun.zeroed(def, s, Vec3.directionFromRotation(pitch, yaw).normalize(),
                    o == null ? null : new Vec3(o.x, o.y, o.z));
            if (o != null) {
                CROSS_ORIGIN.set(o);
            }
            crossState = s;
            CROSS_AIM[0] = pitch;
            CROSS_AIM[1] = yaw;
            CROSS_ZERO[0] = (float) Math.toDegrees(-Math.asin(z.y)) - pitch;
            CROSS_ZERO[1] = Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-z.x, z.z)) - yaw);
        }
        cam.rotation().transformInverse(look(pitch, yaw, TIP));
        cam.rotation().transformInverse(look(pitch + CROSS_ZERO[0], yaw + CROSS_ZERO[1], W));
        QZ.rotationTo(TIP, W).transform(V);
        var win = Minecraft.getInstance().getWindow();
        if (worldProjFrame == frame) {
            CROSS[2] = ViewmodelMath.vanish(WORLD_PROJ, V, win.getWidth(), win.getHeight(), CROSS) ? 1 : -1;
        }
    }

    /** Level projection of the main pass (feed passes skipped): the crosshair's camera. */
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL && !FeedPass.active()) {
            WORLD_PROJ.set(e.getProjectionMatrix());
            worldProjFrame = frame;
        }
    }

    /** World point through {@link #WORLD_PROJ} (bob translation included: {@code w = 1}) -> window px. */
    static boolean project(Vec3 world, float[] out) {
        if (worldProjFrame != frame) {
            return false;
        }
        Camera cam = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 d = world.subtract(cam.getPosition());
        cam.rotation().transformInverse(W.set((float) d.x, (float) d.y, (float) d.z));
        WORLD_PROJ.transform(WORLD_POINT.set(W, 1));
        if (WORLD_POINT.w <= 1e-6F) {
            return false;
        }
        var win = Minecraft.getInstance().getWindow();
        out[0] = (WORLD_POINT.x / WORLD_POINT.w + 1) / 2 * win.getWidth();
        out[1] = (1 - WORLD_POINT.y / WORLD_POINT.w) / 2 * win.getHeight();
        return true;
    }

    /** {@code Entity.calculateViewVector} in float trig, unit. */
    private static Vector3f look(float pitchDeg, float yawDeg, Vector3f out) {
        float p = ViewmodelMath.rad(pitchDeg), y = ViewmodelMath.rad(yawDeg), c = (float) Math.cos(p);
        return out.set(-(float) Math.sin(y) * c, -(float) Math.sin(p), (float) Math.cos(y) * c);
    }

    private static final class Probe implements HandFrame.Wall {
        AbstractClientPlayer p;
        Camera cam;
        GunDef def;
        GunState state;
        float sprint;
        long nanos;

        void set(AbstractClientPlayer p, Camera cam, GunDef def, GunState state, float sprint, long nanos) {
            this.p = p;
            this.cam = cam;
            this.def = def;
            this.state = state;
            this.sprint = sprint;
            this.nanos = nanos;
        }

        @Override
        public void resolve(HandFrame h) {
            wall(h);
        }
    }

    private static final Probe WALL = new Probe();

    private static final class Drop implements HandFrame.LeadDrop {
        GunDef def;
        GunState state;
        GunRig rig;
        MagRig magRig;
        float hinge;

        void set(GunDef def, GunState state, GunRig rig, MagRig magRig, float hinge) {
            this.def = def;
            this.state = state;
            this.rig = rig;
            this.magRig = magRig;
            this.hinge = hinge;
        }

        @Override
        public float drop(Matrix4f x, float tanHalf) {
            return DrawLead.drop(def, state, rig, magRig, DRAW_STATE.magPose(), hinge, x, tanHalf);
        }
    }

    private static final Drop LEAD_DROP = new Drop();

    /**
     * Wall: butt -> muzzle of the unpulled pose against blocks; overlap + {@link #WALL_MARGIN} => pull back along the
     * gun axis, then the ready pose. No muzzle => none. Lying: block tops ignored (gun rests on the ground; counted => MG42 prone 30 deg down tilted 55 deg, fire blocked while it eased
     * back, user 2026-12-04).
     */
    private static void wall(HandFrame h) {
        AbstractClientPlayer p = WALL.p;
        Camera cam = WALL.cam;
        GunDef def = WALL.def;
        GunState state = WALL.state;
        float sprint = WALL.sprint;
        long nanos = WALL.nanos;
        wallFrame = frame;
        float need = 0;
        muzzleFrame(def, state, reference, MUZZLE_FRAME);
        h.pose(sprint, 0, 0, XS);
        // TODO: ClipContext + Vec3 + BlockHitResult allocated per frame; Level.clip takes no reusable context.
        boolean lying = AhfStance.posture(p).lying();
        // Lying, looking up: a shoulder launcher's tail sinks into the ground, so its line starts at the eye.
        Vec3 from = lying ? cam.getPosition() : toWorld(cam, POSE.butt);
        Vec3 to = toWorld(cam, XS.mul(MUZZLE_FRAME, DRAW).getTranslation(TIP));
        BlockHitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS
                && !(hit.getDirection() == Direction.UP && lying)) {
            need = (float) to.distanceTo(hit.getLocation()) + WALL_MARGIN;
        }
        float pullTo = Math.min(need, PULL_MAX);
        float readyTo = Ease.smooth(Mth.clamp((need - PULL_MAX) / READY_SPAN, 0, 1));
        float dt = Mth.clamp((nanos - wallNanos) / 1e9F, 0, 0.25F), k = (float) Math.exp(-dt / WALL_TAU_S);
        wallNanos = nanos;
        h.pull = pullTo + (h.pull - pullTo) * k;
        float d = (float) Math.exp(-READY_OMEGA * dt), n = (wallReadyRate + READY_OMEGA * (wallReady - readyTo)) * dt;
        wallReady = Mth.clamp(readyTo + (wallReady - readyTo + n) * d, 0, 1);
        wallReadyRate = (wallReadyRate - READY_OMEGA * n) * d;
        h.ready = (pistolHold ? -1 : 1) * wallReady * h.handsFree();
    }

    public static float worldFovNow() {
        return worldFov;
    }

    /**
     * Pose inputs for {@code def} once per frame: reference pose + its mounted aim points, full-ADS alignment, butt,
     * {@code P_ads} ({@link WeaponPose#ads}), posture pocket.
     */
    private static void prepare(GunDef def, GunState s, GunRig rig, GunAnimator anim, float now) {
        if (preparedDef == def && preparedFrame == frame) {
            return;
        }
        preparedDef = def;
        preparedFrame = frame;
        reference = anim.base() == GunAnimator.Base.IDLE_EMPTY ? rig.referenceEmpty : rig.reference;
        MountRender.draw(def, s, reference, null, 0, 0, DirectPass.HAND, REF_AIMS);
        align(def, s, rig, now, ALIGNED);
        if (!rig.buttSet) {
            rig.deriveButt(ALIGNED);
        }
        WeaponPose.ads(ALIGNED, rig.metres, rig.butt, P_ADS, BUTT_ADS);
        GunDef.Pose pose = PoseOverrides.effective(def);
        List<Sights.Sight> list = SightControl.list(def, s);
        int active = Math.min(Math.max(SightControl.active(), 0), list.size() - 1);
        System.arraycopy(clearance(def, s, rig, list, active), 0, CLEAR, 0, CLEAR.length);
        clearActive = CLEAR[0];
        CLEAR[0] = Float.isFinite(CLEAR[0]) ? CLEAR[0] : -1;
        CLEAR[7] = Float.isFinite(CLEAR[7]) ? CLEAR[7] : -1;
        adsCut = CLEAR[6];
        WeaponPose.clampOffset(pose.hipOffset(), HIP_OFFSET);
        pistolHold = WeaponPose.pistol(rig.length, rig.buttNode >= 0, pose.hold());
        gripSeated = WeaponPose.gripSeated(rig.length, rig.buttNode >= 0, pose.hold());
        POCKET.set(WeaponPose.pocket(rig.length, rig.buttNode >= 0, pose.hold())).add(HIP_OFFSET);
        HIP_GRIP_ADS.set(BUTT_ADS);
        hipGripSource = "rear fallback";
        if (gripSeated) {
            hipGripSource = rig.semantic.require(RigRole.GRIP_RIGHT).gltfNodeName();
            reference[rig.roleSlot(RigRole.GRIP_RIGHT)].getTranslation(TIP);
            if (pistolHold) {
                adsCut = WeaponPose.seatGrip(P_ADS, TIP, HIP_GRIP_ADS, BUTT_ADS, adsCut);
            } else {
                P_ADS.transformPosition(TIP, HIP_GRIP_ADS);
            }
        }
        runPivot(rig);
        PIVOT_POSE.pose(P_ADS, BUTT_ADS, gripSeated ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, 0, 1, HAND.pull, 0,
                RUN_NONE, RUN_STILL, RUN_STILL, rig.buttNode >= 0, RUN_HIP);
        muzzleFrame(def, s, reference, MUZZLE_FRAME);
        HAND.runLift = WeaponPose.runLift(RUN_HIP.mul(MUZZLE_FRAME).getTranslation(TIP),
                (float) Math.tan(ViewmodelMath.rad(handFov) / 2));
    }

    /**
     * {@link WeaponPose#carryPivot} of the right arm solved on the hip pose (no sprint / sway / recoil); no right grip
     * or arm model => {@link WeaponPose#RUN_PIVOT}.
     */
    private static void runPivot(GunRig rig) {
        PlayerArms arms = PlayerArms.get();
        if (arms == null || !rig.referenceGrip(0, RUN_GRIP)) {
            RUN_PIVOT_VIEW.set(WeaponPose.RUN_PIVOT);
            return;
        }
        PIVOT_POSE.pose(P_ADS, BUTT_ADS, gripSeated ? HIP_GRIP_ADS : null, WeaponPose.RUN_PIVOT, POCKET, 0, 0, 0, 0,
                RUN_NONE, RUN_STILL, RUN_STILL, rig.buttNode >= 0, RUN_HIP);
        boolean hinted = rig.playerArmHintView(0, RUN_VIEW, RUN_HIP, RUN_HINT);
        RUN_HIP.mul(RUN_GRIP);
        if (pistolHold) ArmViewPose.shoulder(false, RUN_SHOULDER);
        else ArmViewPose.stance(false, 0, RUN_SHOULDER);
        ArmViewPose.solve(RUN_HIP.getTranslation(RUN_WRIST), RUN_HIP.getUnnormalizedRotation(RUN_HAND).normalize(),
                RUN_SHOULDER, hinted ? RUN_HINT.sub(RUN_SHOULDER) : ArmViewPose.RIGHT_POLE, hinted, arms.lengths,
                pistolHold ? PISTOL_REACH : 0, ArmViewPose.MAX_REACH, null, 0, ARM_UPPER, ARM_LOWER, RUN_PIVOT_VIEW);
        WeaponPose.carryPivot(RUN_PIVOT_VIEW, RUN_WRIST);
    }

    /** {@link #CLEAR} row of sight {@code i} ({@link #aligned}; cached). */
    private static float[] clearance(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i) {
        aligned(def, s, rig, list, i, RAW);
        List<Object> key = List.of(rig, reference, s.attachments(), s.magnifier(), s.under(), i,
                ViewObservers.get().barrelSampling() ? Math.round(worldFov) : 0);
        float[] row = CLEARANCE.get(key);
        if (row == null) {
            if (CLEARANCE.size() > 64) {
                CLEARANCE.clear();
            }
            row = clearance(def, s, rig, RAW);
            CLEARANCE.put(key, row);
        }
        return row;
    }

    private static void muzzleFrame(GunDef def, GunState state, Matrix4f[] palette, Matrix4f out) {
        MountRender.muzzle(def, state, palette, out);
    }

    /** Turn lag ({@link #TURN_LAG}) about the current contact pivot (returned; null => none); {@link #turnLag} carries the same angles into the shot. */
    @Nullable
    private static Vector3f turnLag(GunDef def, GunState state, GunRig rig, MagDraw mag, MagRig magazineRig) {
        long now = System.nanoTime();
        if (!rig.handlingPivot(pistolHold, HANDLING_PIVOT_MODEL)) {
            TURN_INERTIA.sample(0, 0, now, TURN_LAG);
            return null;
        }
        HANDLING_PIVOT_METERS.set(HANDLING_PIVOT_MODEL).mul(def.metresPerUnit());
        HANDLING.clear();
        MassProperties gunMass = ModelMassProperties.resolve(rig.model, def.massKg(), def.massProperties(),
                def.metresPerUnit());
        HANDLING.add(gunMass, HANDLING_IDENTITY.identity(), def.metresPerUnit(), def.metresPerUnit(),
                HANDLING_PIVOT_METERS);
        MountRender.visit(def, state, rig.reference, (attachment, path, model, rest, frame) -> {
            float mpu = Tree.metresPerUnit(def, state.attachments(), path);
            MassProperties properties = ModelMassProperties.resolve(model, attachment.massKg(),
                    attachment.massProperties(), mpu);
            HANDLING.add(properties, frame, mpu, def.metresPerUnit(),
                    HANDLING_PIVOT_METERS);
        });
        if (mag != null && magazineRig != null) {
            HANDLING_MAG_POSE.set(DRAW_STATE.magPose());
            float magazineMassKg = mag.def().massKg();
            MagRef seated = state.mag().orElse(null);
            if (seated != null && seated.def() == mag.def()) {
                magazineMassKg = (float) Weights.magazine(mag.def(), seated.contents());
            }
            MassProperties magazineProperties = ModelMassProperties.resolve(magazineRig.model, mag.def().massKg(),
                    mag.def().massProperties(), mag.def().metresPerUnit());
            magazineProperties = withMass(magazineProperties, magazineMassKg);
            HANDLING.add(magazineProperties, HANDLING_MAG_POSE, mag.def().metresPerUnit(),
                    def.metresPerUnit(), HANDLING_PIVOT_METERS);
        }
        HANDLING.scale(serverTurnInertiaMultiplier);
        TURN_INERTIA.sample(HANDLING.pitchKgM2(), HANDLING.yawKgM2(), now, TURN_LAG);
        float stressHz = ViewObservers.get().stressHz();
        if (stressHz > 0) {
            float ph = (now % 10_000_000_000L) / 1_000_000_000F * stressHz * Mth.TWO_PI;
            TURN_LAG.set(TurnInertia.MAX_LAG_DEG * Mth.cos(ph), TurnInertia.MAX_LAG_DEG * Mth.sin(ph));
        }
        return HANDLING_PIVOT_MODEL;
    }

    private static MassProperties withMass(MassProperties properties, float massKg) {
        if (properties.massKg() <= 0 || massKg == properties.massKg()) {
            return new MassProperties(massKg, properties.centerOfMass(),
                    properties.massKg() <= 0 ? new Vector3f() : properties.principalInertia());
        }
        return new MassProperties(massKg, properties.centerOfMass(),
                properties.principalInertia().mul(massKg / properties.massKg()));
    }

    public static void turnInput(float yawDeltaDeg, float pitchDeltaDeg, long timeNanos) {
        TURN_INERTIA.recordTurn(yawDeltaDeg, pitchDeltaDeg, timeNanos);
    }

    /** Last drawn turn lag, degrees {@code [yaw, pitch]} (aim offset convention), added. */
    public static void turnLag(float[] out) {
        out[0] += TURN_LAG.x;
        out[1] += TURN_LAG.y;
    }

    public static void resetTurnInertia() {
        TURN_INERTIA.reset();
    }

    static void onServerRules(ServerRulesEvent rules) {
        serverTurnInertiaMultiplier = Math.clamp(rules.turnInertiaMultiplier(), 0, 5);
    }

    /** Drawn ADS eye relief of the active sight, m (+inf: nothing on the line of sight). */
    public static float relief() {
        return clearActive;
    }

    /** Resource reload: models replaced. */
    public static void onReload() {
        CLEARANCE.clear();
    }

    /**
     * {@link #CLEAR} row of the gun + mounts under {@code eye} (full ADS): centre-ray blocker within {@link #BLOCK_NEAR}
     * => cut through it; tube clearance beyond that cut. Harness ({@link ViewObserver#barrelSampling}): visible cuts.
     */
    private static float[] clearance(GunDef def, GunState s, GunRig rig, Matrix4fc eye) {
        SightClearance c = SIGHT_CLEARANCE;
        float[] row = new float[CLEAR.length];
        c.begin();
        int[] hidden = placed.hidden(rig.hidden);
        c.add(rig.model, reference, eye, hidden, hidden.length);
        MountRender.visit(def, s, reference, (attachment, path, model, rest, frame) -> {
            int[] lenses = pipLenses(attachment, model);
            c.add(model, rest, DRAW.set(eye).mul(frame), lenses, lenses.length);
        });
        float block = c.block(BLOCK_NEAR);
        float cut = block > 0 ? block + WeaponPose.BLOCK_MARGIN : 0;
        row[0] = c.clearance(cut);
        row[1] = c.tube;
        row[2] = c.triangles();
        row[6] = cut;
        row[7] = c.behind();
        ViewObserver view = ViewObservers.get();
        if (view.barrelSampling()) {
            var win = Minecraft.getInstance().getWindow();
            float tanY = (float) Math.tan(ViewmodelMath.rad(worldFov) / 2), tanX = tanY * win.getWidth() / win.getHeight();
            row[3] = c.cuts(0, Math.max(WeaponPose.HAND_NEAR, cut), tanX, tanY);
        }
        view.clearanceRun();
        return row;
    }

    /** PiP lens node slots: glass, never a line-of-sight blocker (non-PiP lenses already zeroed). */
    private static int[] pipLenses(AttachmentDef a, GemRenderGltfModel model) {
        int[] out = new int[a.sightCount()];
        int n = 0;
        for (int channel = 0; channel < a.sightCount(); channel++) {
            AttachmentDef.Sight sight = a.sight(channel);
            if (sight.pip()) {
                out[n++] = model.layout().nodeTable().slotOfName(a.lensNode(sight));
            }
        }
        return Arrays.copyOf(out, n);
    }

    /**
     * Shot origin: eye -> muzzle, world axes, of the pose at the player's tick rotation + {@code off} (deg), tick ADS /
     * sprint, this frame's wall pull, tick shoulder ({@link ShoulderSwap}); muzzle and {@link #SHOT_TURN} of the last hand
     * frame. Null => model not loaded.
     */
    @Nullable
    public static Vector3f shotOrigin(LocalPlayer p, GunDef def, GunState s, float ads, float sprint, float[] off,
                                      float[] lead, Vector3f out) {
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = LocalGun.animator();
        SHOT_TURN[0] = SHOT_TURN[1] = 0;
        if (rig == null || anim == null) {
            return null;
        }
        prepare(def, s, rig, anim, LocalGun.now(0));
        boolean drawn = turnDef == def && turnFrame == frame;
        if (drawn) {
            MUZZLE_FRAME.set(POSED_MUZZLE);
        } else {
            muzzleFrame(def, s, reference, MUZZLE_FRAME);
        }
        float yaw = p.getYRot(), pitch = p.getXRot(), roll = AhfStance.cameraRoll(p, 1);
        HandFrame.offsets(yaw, pitch, roll, yaw, pitch, roll, off, lead, QS, Q, QA, QR);
        float e = Ease.smooth(ads);
        float es = Ease.smooth(sprint) * (drawn ? HAND.posedShare : 1);
        Vector3f sway = HAND.shotSway(Minecraft.getInstance().options.bobView().get(), p.walkDist, e, es,
                LocalGun.stanceFactor(), TIP);
        SHOT_POSE.pose(P_ADS, BUTT_ADS, gripSeated ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, e,
                es, HAND.pull, HAND.ready, sway, QA, QR, rig.buttNode >= 0, XS);
        float shoulder = AhfStance.shoulder(p, 1);
        if (shoulder > 0) {
            SHOT_REST_POSE.pose(P_ADS, BUTT_ADS, gripSeated ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, e, es,
                    HAND.pull, HAND.ready, HandFrame.NO_SWAY, HandFrame.NO_TURN, HandFrame.NO_TURN,
                    rig.buttNode >= 0, SHOT_REST).mul(ShoulderSwap.plane(P_ADS, e, rig.bore(), SHOT_PLANE));
            ShoulderSwap.pose(XS, SHOT_REST, shoulder);
        }
        WeaponPose.camera(yaw, pitch, roll, QS);
        if (drawn) {
            System.arraycopy(TURN, 0, SHOT_TURN, 0, 2);
        } else {
            ShotRules.turn(new Vec3(QS.transform(barrel(XS, W))), pitch + off[1], yaw + off[0], SHOT_TURN);
        }
        XS.mul(MUZZLE_FRAME).getTranslation(out);
        return QS.transform(out);
    }

    /** Undoes {@code renderHandsWithItems}' xBob/yBob lag. */
    public static void counterVanilla(LocalPlayer p, float pt, Matrix4f m) {
        float xBob = Mth.lerp(pt, p.xBobO, p.xBob);
        float yBob = Mth.lerp(pt, p.yBobO, p.yBob);
        m.rotateY(ViewmodelMath.rad(-(p.getViewYRot(pt) - yBob) * 0.1F))
                .rotateX(ViewmodelMath.rad(-(p.getViewXRot(pt) - xBob) * 0.1F));
    }

    /**
     * Full-ADS sight alignment ({@link SightAlign}) on the reference pose -> {@code out} (model -> view, model units):
     * active sight's eye frame onto the view axis, upright, blended from the previous sight over
     * {@link SightControl#SWITCH_S}.
     */
    private static void align(GunDef def, GunState s, GunRig rig, float now, Matrix4f out) {
        List<Sights.Sight> list = SightControl.list(def, s);
        int prev = SightControl.previous();
        float w = prev < 0 || prev >= list.size() ? 1 : SightControl.blend(now);
        for (int k = 0; k < 2; k++) {
            int i = k == 0 ? Math.min(Math.max(SightControl.active(), 0), list.size() - 1) : prev;
            float wk = k == 0 ? w : 1 - w;
            AIM[k] = false;
            CANT[k] = 0;
            if (wk == 0 || i < 0 || i >= list.size()) {
                continue;
            }
            CANT[k] = list.get(i).cant();
            AIM[k] = aim(def, s, rig, list, i, FRAME[k]);
        }
        ALIGN.blend(AIM[0] ? FRAME[0] : null, CANT[0], AIM[1] ? FRAME[1] : null, CANT[1], w).apply(1, out);
    }

    /**
     * Sight {@code i} at full ADS, no sway, no switch blend: gun model space -> view, metres ({@link WeaponPose#ads};
     * {@link PipScope} frame F). {@link #REF_AIMS} = this frame's.
     */
    /** Irons' line of sight crossed by a fitted attachment (full-ADS iron view); per attachment tree. */
    public static boolean ironsObstructed() {
        return ironsObstructed;
    }

    private static void ironsObstructed(GunDef def, GunState s, GunRig rig) {
        if (s.attachments() == obstructionFor && rig == obstructionRig) {
            return;
        }
        obstructionFor = s.attachments();
        obstructionRig = rig;
        List<Sights.Sight> list = SightControl.list(def, s);
        ironsObstructed = false;
        if (list.getFirst().path() != null || list.getFirst().canted() || s.attachments().isEmpty()) {
            return;
        }
        Matrix4f eye = new Matrix4f();
        aligned(def, s, rig, list, 0, eye);
        SightClearance c = SIGHT_CLEARANCE;
        c.begin();
        MountRender.visit(def, s, reference, (attachment, path, model, rest, frame) ->
                c.add(model, rest, new Matrix4f(eye).mul(frame), NO_HIDE, 0));
        ironsObstructed = c.block(OBSTRUCTION_M) > 0;
    }

    /** Attachment on the iron line of sight within this far ahead of the eye, m => irons skipped. */
    static final float OBSTRUCTION_M = 2;
    private static boolean ironsObstructed;
    @Nullable
    private static Map<Slot, Mount> obstructionFor;
    @Nullable
    private static GunRig obstructionRig;

    static Matrix4f aligned(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i, Matrix4f out) {
        Sights.Sight sight = list.get(i);
        ALIGN.solve(aim(def, s, rig, list, i, FRAME[0]) ? FRAME[0] : null, sight.cant());
        return WeaponPose.ads(ALIGN.apply(1, DRAW), rig.metres, rig.butt, out, TIP);
    }

    /**
     * Eye frame of sight {@code i} on the reference pose, gun model space. Iron: SIGHT_REAR -> SIGHT_FRONT line, eye
     * depth at {@link #cheekPoint}; {@code ads.ladder} (no armed underbarrel, uncanted) => {@link #ladderLine} ->
     * {@link GunRig#leafAngle} (SIGHT_LEAF) / {@link GunRig#aperture}. Mounted: its {@link #REF_AIMS} eye frame.
     * {@link Sights#WEAPON}: {@link #weaponAim}. Armed underbarrel => its ladder turn. False => mounted model not loaded.
     */
    private static boolean aim(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i, Matrix4f frame) {
        Sights.Sight sight = list.get(i);
        if (sight.weapon()) {
            return weaponAim(def, s, rig, sight, frame);
        }
        List<Slot> under = Underbarrel.selected(s);
        if (sight.path() == null) {
            if (under == null && def.ads().ladder() != null && !sight.canted()) {
                Vector3f a0 = reference[rig.aim].getTranslation(WEAPON_A0);
                Vector3f travel = reference[rig.aimTravel].transformDirection(WEAPON_TRAVEL.set(0, 1, 0));
                ladderLine(def, s, rig, a0, reference[rig.front].getTranslation(WEAPON_POST), travel, def,
                        sight.zeroRange(), frame);
                List<Float> drum = def.ads().drum();
                if (!drum.isEmpty()) {
                    rig.leafAngle = ViewmodelMath.rad(drum.get(Math.min(sight.zero(), drum.size() - 1)));
                    rig.aperture = slide(a0, travel, frame);
                } else if (rig.leaf >= 0) {
                    rig.leafAngle = ViewmodelMath.leafAngle(reference[rig.leaf], a0, frame);
                } else {
                    rig.aperture = slide(a0, travel, frame);
                }
                return true;
            }
            ModelFrames.lineFrame(reference[rig.aim], reference[rig.front], frame);
            if (rig.cheek >= 0) {
                Vector3f rear = frame.getTranslation(new Vector3f());
                Vector3f cheek = cheekPoint(s, rig, new Vector3f());
                Vector3f forward = frame.transformDirection(new Vector3f(0, 0, -1)).normalize();
                frame.setTranslation(rear.fma(cheek.sub(rear).dot(forward), forward));
            }
            if (sight.canted()) {
                float[] d = Sights.cantedOffset(def, s);
                float mm = 1000 * def.metresPerUnit();
                frame.translate(d[0] / mm, d[1] / mm, 0).rotateZ(ViewmodelMath.rad(-sight.cant()));
                // TODO: armed underbarrel's ladder not turned here (Zeroing.ladder's up is the world's, not the cant's).
                return true;
            }
        } else {
            int a = i - (list.getFirst().path() == null ? 1 : 0);
            if (a >= REF_AIMS.count || !REF_AIMS.valid[a]) {
                return false;
            }
            frame.set(REF_AIMS.eyeFrames[a]);
            railEye(def, s, rig, sight, frame);
        }
        if (under != null) {
            Mount m = Tree.mount(s.attachments(), under);
            GunDef weapon = m.def().weapon();
            GunDef.Ads ads = weapon.ads();
            if (ads.ladder() != null) {
                ladder(def, s, rig, weapon, ads.zeros().get(Math.min(m.zero(), ads.zeros().size() - 1)), frame);
            }
        }
        return true;
    }

    /**
     * {@link Sights#WEAPON}: {@link #ladderLine} + {@link #slide} of its {@code sight_rear} (travel = parent +Y) ->
     * {@code sight_front}, host CHEEK -> {@link #aperture}. False => model not loaded.
     */
    private static boolean weaponAim(GunDef def, GunState s, GunRig rig, Sights.Sight sight, Matrix4f frame) {
        GemRenderGltfModel model = MountRender.underFrame(def, s, reference, WEAPON_MOUNT);
        if (model == null) {
            return false;
        }
        Matrix4f[] rest = MountRender.rest(model);
        AttachmentDef a = Tree.mount(s.attachments(), sight.path()).def();
        RigNode rear = a.semanticRig().require(RigRole.SIGHT_REAR);
        Vector3f a0 = WEAPON_M.set(WEAPON_MOUNT).mul(rest[rear.nodeSlot()]).getTranslation(WEAPON_A0);
        Vector3f post = WEAPON_M.set(WEAPON_MOUNT).mul(rest[a.semanticRig().require(RigRole.SIGHT_FRONT).nodeSlot()])
                .getTranslation(WEAPON_POST);
        Vector3f travel = WEAPON_M.set(WEAPON_MOUNT).mul(rest[rear.parentSlot()])
                .transformDirection(WEAPON_TRAVEL.set(0, 1, 0));
        ladderLine(def, s, rig, a0, post, travel, a.weapon(), sight.zeroRange(), frame);
        aperture = slide(a0, travel, frame);
        return true;
    }

    /**
     * Aperture {@code a0} -> {@code post}, eye at {@link #cheekPoint} depth (no CHEEK => aperture), turned about the post until the
     * muzzle's {@code -z} = {@code weapon}'s ladder launch ({@link #WEAPON_TURNS} passes of {@link #ladder}; last
     * residual about the eye) -> {@code frame} (+Y toward {@code travel}).
     */
    private static void ladderLine(GunDef def, GunState s, GunRig rig, Vector3f a0, Vector3f post, Vector3f travel,
                                   GunDef weapon, float range, Matrix4f frame) {
        Vector3f forward = WEAPON_F.set(post).sub(a0).normalize();
        float depth = rig.cheek < 0 ? post.distance(a0)
                : WEAPON_E.set(post).sub(cheekPoint(s, rig, WEAPON_E2)).dot(forward);
        for (int k = 0; k < WEAPON_TURNS; k++) {
            Vector3f eye = WEAPON_E.set(post).fma(-depth, forward);
            Vector3f z = WEAPON_E2.set(forward).negate();
            Vector3f y = WEAPON_Y.set(travel).fma(-WEAPON_Y.dot(z), z).normalize();
            Vector3f x = WEAPON_X.set(y).cross(z).normalize();
            frame.set(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0, z.x, z.y, z.z, 0, eye.x, eye.y, eye.z, 1);
            ladder(def, s, rig, weapon, range, frame);
            frame.transformDirection(forward.set(0, 0, -1)).normalize();
        }
    }

    /** {@link #ladderLine} {@code frame}'s height on {@code travel} from {@code a0}, travel units. */
    private static float slide(Vector3f a0, Vector3f travel, Matrix4f frame) {
        Vector3f forward = frame.transformDirection(WEAPON_F.set(0, 0, -1)).normalize();
        Vector3f w0 = WEAPON_E2.set(a0).sub(frame.getTranslation(WEAPON_E));
        float b = travel.dot(forward), d = travel.dot(w0), e = forward.dot(w0);
        return (b * e - d) / (travel.lengthSquared() - b * b);
    }

    /** {@link #ladderLine} passes; residual turn {@link ViewObserver#ladderResidual} after the last. */
    static final int WEAPON_TURNS = 4;
    /** Last {@link #weaponAim} aperture height, model units. */
    static float aperture;
    private static final Matrix4f WEAPON_MOUNT = new Matrix4f(), WEAPON_M = new Matrix4f();
    private static final Vector3f WEAPON_A0 = new Vector3f(), WEAPON_POST = new Vector3f(),
            WEAPON_TRAVEL = new Vector3f(), WEAPON_F = new Vector3f(), WEAPON_E = new Vector3f(),
            WEAPON_E2 = new Vector3f(), WEAPON_X = new Vector3f(), WEAPON_Y = new Vector3f();

    /**
     * Ladder: {@code frame} turned about the eye so the muzzle's {@code -z} = {@link Zeroing#ladderLocal}'s launch
     * direction for {@code weapon}'s {@code ads.ladder} at {@code range} (frame: x right, y up, -z forward). Turn =
     * mark error ({@link ViewObserver#ladderResidual}).
     */
    private static void ladder(GunDef def, GunState s, GunRig rig, GunDef weapon, float range, Matrix4f frame) {
        muzzleFrame(def, s, reference, LADDER_MUZZLE);
        frame.invertAffine(LADDER_INV).mul(LADDER_MUZZLE, LADDER_MUZZLE);
        Vector3f o = LADDER_MUZZLE.getTranslation(LADDER_O).mul(rig.metres);
        Vec3 l = Zeroing.ladderLocal(new Vec3(o.x, o.y, -o.z), range,
                Zeroing.ladderFlight(weapon.ads().ladder(), weapon));
        Vector3f bore = LADDER_MUZZLE.transformDirection(LADDER_O.set(0, 0, -1)).normalize();
        LADDER_Q.rotationTo(bore, LADDER_L.set((float) l.x, (float) l.y, (float) -l.z));
        ViewObservers.get().ladderResidual((float) Math.toDegrees(2 * Math.atan2(Math.sqrt(LADDER_Q.x * LADDER_Q.x
                + LADDER_Q.y * LADDER_Q.y + LADDER_Q.z * LADDER_Q.z), Math.abs(LADDER_Q.w))));
        frame.rotate(LADDER_Q.conjugate());
    }


    private static final Matrix4f LADDER_MUZZLE = new Matrix4f();
    private static final Matrix4f LADDER_INV = new Matrix4f();
    private static final Vector3f LADDER_O = new Vector3f();
    private static final Vector3f LADDER_L = new Vector3f();
    private static final Quaternionf LADDER_Q = new Quaternionf();

    /**
     * Sight on a rail: eye along the line of sight := the rail's {@code eye} plane, none => {@link #cheekPoint} (gun
     * stays at the face, the optic slides) within {@link #EYE_SLACK} of the optic's own SIGHT_EYE; raised add-on magnifier on that rail =>
     * {@link #MAGNIFIER_RELIEF_MM} or more behind its body.
     */
    private static void railEye(GunDef def, GunState s, GunRig rig, Sights.Sight sight, Matrix4f frame) {
        GunDef.SlotDef sd = def.slots().get(sight.path().getFirst());
        GunDef.Rail r = sd == null || sd.rail() == null ? null : def.rails().get(sd.rail());
        if (r == null) {
            return;
        }
        Vector3f eye = r.eye() == null ? cheekPoint(s, rig, RAIL_B) : onRail(def, rig, sd.rail(), r.eye());
        Vector3f at = frame.getTranslation(RAIL_C);
        Vector3f forward = frame.transformDirection(RAIL_D.set(0, 0, -1)).normalize();
        float along = eye.sub(at).dot(forward);
        if (r.eye() == null) {
            along = Math.clamp(along, -EYE_SLACK / rig.metres, EYE_SLACK / rig.metres);
        }
        float behind = magnifierRearMm(def, s, sd.rail());
        if (!Float.isNaN(behind)) {
            along = Math.min(along, onRail(def, rig, sd.rail(), behind - MAGNIFIER_RELIEF_MM).sub(at).dot(forward));
        }
        frame.setTranslation(at.fma(along, forward));
    }

    /** {@code mm} from {@code rail_start} toward {@code rail_end}, reference pose. */
    private static Vector3f onRail(GunDef def, GunRig rig, String id, float mm) {
        SemanticInterface rail = rig.semantic.interfaceById(id);
        Vector3f start = reference[rail.require(RigRole.RAIL_START).nodeSlot()].getTranslation(RAIL_A);
        return reference[rail.require(RigRole.RAIL_END).nodeSlot()].getTranslation(RAIL_B).sub(start)
                .mul(mm / def.railLengthMm(id)).add(start);
    }

    /** Rear face of the raised add-on magnifier on gun rail {@code id}, mm from {@code rail_start}; NaN none. */
    private static float magnifierRearMm(GunDef def, GunState s, String id) {
        if (s.magnifier()) {
            for (Map.Entry<Slot, Mount> e : s.attachments().entrySet()) {
                AttachmentDef a = e.getValue().def();
                GunDef.SlotDef sd = def.slots().get(e.getKey());
                if (a.slot().equals(Slot.MAGNIFIER) && sd != null && id.equals(sd.rail())) {
                    return e.getValue().notch() * GunDef.Rail.PITCH_MM - a.mountRearMm(def.metresPerUnit());
                }
            }
        }
        return Float.NaN;
    }

    /** G33 bore rim => ~60 % of the screen height at its 3x. */
    private static final float MAGNIFIER_RELIEF_MM = 80;

    /** m; cheek point 11 cm behind an ACOG => its lens 15 % of the screen height. */
    private static final float EYE_SLACK = 0.006F;
    private static final Vector3f RAIL_A = new Vector3f(), RAIL_B = new Vector3f(), RAIL_C = new Vector3f(),
            RAIL_D = new Vector3f();

    /**
     * ADS eye point, reference pose: CHEEK, moved {@link GunState#cheek} x {@link GunDef.Rail#PITCH_MM} toward CHEEK_END
     * (clamped to its last notch, as {@link GunDef#cheekNotches}).
     */
    private static Vector3f cheekPoint(GunState s, GunRig rig, Vector3f out) {
        reference[rig.cheek].getTranslation(out);
        if (rig.cheekEnd < 0 || s.cheek() == 0) {
            return out;
        }
        reference[rig.cheekEnd].getTranslation(CHEEK_END);
        float mm = out.distance(CHEEK_END) * rig.metres * 1000;
        int last = (int) Math.floor(mm / GunDef.Rail.PITCH_MM + 1e-4);
        return out.lerp(CHEEK_END, Math.min(s.cheek(), last) * GunDef.Rail.PITCH_MM / mm);
    }

    private static final Vector3f CHEEK_END = new Vector3f();

    private static final Matrix4f ARM_DRAWN = new Matrix4f();
    private static final Vector3f ARM_RIGHT_WRIST = new Vector3f(), ARM_JOINT = new Vector3f();

    /**
     * {@link PlayerArms} from the shoulder ({@link ArmViewPose#stance}, pistol: square) to the hand goals on the drawn gun.
     * {@code mirror}: other arm ({@link ShoulderSwap#arm}), {@code renderMatrix} = {@link ShoulderSwap#mirrorX} of
     * {@code drawn}; held parts {@link GunRig#mirroredWristOnParts}; side bolt / handle work {@link #work}.
     */
    /** One-hand grip: support wrist parked {@link #PARK_DROP} / {@link #PARK_FORWARD} arm lengths off its shoulder. */
    private static final float PARK_DROP = 0.9F, PARK_FORWARD = 0.1F, SUPPORT_OFF_S = 0.25F;
    private static final Vector3f PARKED = new Vector3f();
    /** 0 = support hand on its grip .. 1 = parked. */
    private static float supportOff;
    /** Support hand off the gun, on a gunner's barrel ({@link HelpingHands}); goal in view space. */
    private static float helping;
    private static final Vector3f HELP = new Vector3f();
    private static final Quaternionf HELP_TURN = new Quaternionf();
    /** Nearer goal => forearms fill the screen, m ahead of the eye. */
    private static final float HELP_NEAR = 0.55F;
    private static ItemStack offHand = ItemStack.EMPTY;
    private static float offHandUp;
    private static final Vector3f SHIFT = new Vector3f();
    private static long supportAt;

    private static void supportOff(boolean released) {
        long now = System.nanoTime();
        float dt = supportAt == 0 ? 0 : Math.min((now - supportAt) * 1e-9F, 0.1F);
        supportAt = now;
        supportOff = Math.clamp(supportOff + (released ? dt : -dt) / SUPPORT_OFF_S, 0, 1);
    }

    private static void solveArms(GunRig rig, Matrix4f renderMatrix, Matrix4f drawn, float ads, boolean mirror) {
        PlayerArms arms = PlayerArms.get();
        if (arms == null) return;
        ARM_VIEW.set(BASE_INVERSE).mul(renderMatrix).getUnnormalizedRotation(ARM_DRAWN_ROTATION).normalize();
        ARM_DRAWN_ROTATION.premul(HAND.armTurn.conjugate(PRESENTED));
        long now = System.nanoTime();
        float dt = armSolvedAt == 0 ? 0 : Math.min((now - armSolvedAt) * 1e-9F, 0.1F);
        armSolvedAt = now;
        if (mirror != armsSwapped) {
            armsSwapped = mirror;
            GOALS.forgetHeld();
            arms.swapSides();
            ArmViewPose.Bend.swapMirrored(ARM_BEND[0], ARM_BEND[1]);
        }
        float bodyShoulder = ArmGoals.bodyShoulder(Minecraft.getInstance().gameRenderer.getMainCamera().getXRot());
        for (int side = 0; side < 2; side++) {
            int arm = mirror ? 1 - side : side;
            Vector3f wrist = ARM_WRIST[arm], shoulder = ARM_SHOULDER[arm], poleOut = GOALS.pole[arm];
            rig.playerArmWristView(side, BASE_INVERSE, renderMatrix, wrist);
            if (pistolHold) ArmViewPose.shoulder(side == 1, shoulder);
            else ArmViewPose.stance(side == 1, ads, shoulder);
            if (side == 1 && supportOff > 0) {
                float len = arms.lengths.upper() + arms.lengths.forearm();
                float off = Ease.smooth(supportOff);
                if (offHand.isEmpty()) {
                    PARKED.set(shoulder).add(0, -PARK_DROP * len, -PARK_FORWARD * len);
                } else {
                    OffHandView.wrist(offHand, offHandUp, off, PARKED);
                }
                wrist.lerp(PARKED, off);
            }
            if (side == 1 && helping > 0) wrist.lerp(withinReach(HELP, shoulder, arms.lengths), helping);
            GOALS.oriented[arm] = rig.playerArmOriented(side) && !(side == 1 && Math.max(supportOff, helping) > 0.5F);
            if (GOALS.oriented[arm]) rig.playerArmRotation(side, ARM_DRAWN_ROTATION, GOALS.hand[arm]);
            GOALS.hinted[arm] = false;
            if (rig.playerArmPoleView(side, BASE_INVERSE, renderMatrix, poleOut) != null) {
                HAND.armTurn.conjugate(PRESENTED).transform(poleOut);
            } else {
                if (rig.playerArmHintView(side, BASE_INVERSE, renderMatrix, poleOut)) {
                    poleOut.sub(shoulder);
                    GOALS.hinted[arm] = true;
                } else {
                    poleOut.set(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE);
                }
            }
            if (mirror) {
                ARM_RIGHT_WRIST.set(wrist);
                ShoulderSwap.arm(wrist, shoulder, poleOut, GOALS.oriented[arm] ? GOALS.hand[arm] : null);
                rig.mirroredWristOnParts(side, wrist, ARM_RIGHT_WRIST, ARM_VIEW.set(BASE_INVERSE).mul(renderMatrix),
                        ARM_DRAWN.set(BASE_INVERSE).mul(drawn), dt);
            }
        }
        if (mirror) {
            work(rig, drawn, ads, 0, rig.rightWork(false), rig.rightWork(true));
            work(rig, drawn, ads, 1, rig.leftWork(false), rig.leftWork(true));
        }
        float minReach = pistolHold ? PISTOL_REACH
                - Math.max(0, KICK.z) / (arms.lengths.upper() + arms.lengths.forearm()) : 0;
        for (int arm = 0; arm < 2; arm++) {
            Quaternionf hand = GOALS.oriented[arm] ? GOALS.hand[arm] : null;
            ARM_BEND[arm].limits(rig.def.pose().arms());
            ARM_JOINT.set(ARM_SHOULDER[arm]);
            float twist = ArmViewPose.solve(ARM_WRIST[arm], hand, ARM_SHOULDER[arm], GOALS.pole[arm], GOALS.hinted[arm],
                    arms.lengths, minReach, ArmViewPose.MAX_REACH, ARM_BEND[arm], dt, ARM_UPPER,
                    ARM_LOWER, ARM_ELBOW[arm]);
            if (bodyShoulder > 0 && FirstPersonBody.shoulder(arm == 1, BODY_SHOULDER)) {
                ArmViewPose.reroot(BODY_SHOULDER.sub(ARM_SHOULDER[arm]).mul(bodyShoulder).add(ARM_SHOULDER[arm]),
                        arms.lengths, ARM_SHOULDER[arm], ARM_UPPER, ARM_LOWER);
            } else {
                rootArm(ARM_UPPER, ARM_LOWER, ARM_JOINT, ARM_WRIST[arm], arms.lengths);
            }
            arms.pose(arm, ARM_UPPER, ARM_LOWER, twist * (1 - rig.freeRoll()) * (1 - HAND.freeTwist),
                    ArmViewPose.swing(hand, ARM_LOWER),
                    rig.def.pose().arms().twist());
        }
        ViewObservers.get().armBones(BASE, ARM_SHOULDER[0], ARM_ELBOW[0], ARM_WRIST[0], ARM_SHOULDER[1], ARM_ELBOW[1],
                ARM_WRIST[1]);
    }

    private static final Quaternionf WORK_HAND = new Quaternionf(), WORK_ROT = new Quaternionf();
    private static final Matrix4f WORK_FRAME = new Matrix4f(), DRAWN_FIX = new Matrix4f();
    private static final Vector3f WORK_WRIST = new Vector3f(), WORK_SHOULDER = new Vector3f(),
            WORK_POLE = new Vector3f();

    /**
     * Left shoulder, side bolt / charging handle work ({@link GunRig#rightWork} side 0, {@link GunRig#leftWork} side 1):
     * arm {@code side} -> the right-shoulder {@code side} hand goal, unmirrored on the drawn gun, by {@code w}; other
     * arm -> its last goal, carried by the gun body ({@link ArmGoals#carry}), by {@code hold}. Mirrored path: the other
     * hand reaches across the receiver.
     */
    private static void work(GunRig rig, Matrix4f drawn, float ads, int side, float w, float hold) {
        WORK_FRAME.set(BASE_INVERSE).mul(drawn).mul(rig.palette[rig.weaponSlot]);
        if (!GOALS.carry(1 - side, hold, WORK_FRAME) || w <= 0) return;
        DRAWN_FIX.set(drawn).mul(rig.bodyFix());
        rig.playerArmWristView(side, BASE_INVERSE, DRAWN_FIX, WORK_WRIST);
        ARM_VIEW.set(BASE_INVERSE).mul(DRAWN_FIX).getUnnormalizedRotation(WORK_ROT).normalize();
        WORK_ROT.premul(HAND.presented.conjugate(PRESENTED));
        boolean oriented = rig.playerArmOriented(side);
        if (oriented) rig.playerArmRotation(side, WORK_ROT, WORK_HAND);
        if (pistolHold) ArmViewPose.shoulder(side == 1, WORK_SHOULDER);
        else ArmViewPose.stance(side == 1, ads, WORK_SHOULDER);
        boolean hinted = false;
        if (rig.playerArmPoleView(side, BASE_INVERSE, DRAWN_FIX, WORK_POLE) != null) {
            HAND.presented.conjugate(PRESENTED).transform(WORK_POLE);
        } else {
            if (rig.playerArmHintView(side, BASE_INVERSE, DRAWN_FIX, WORK_POLE)) {
                WORK_POLE.sub(WORK_SHOULDER);
                hinted = true;
            } else {
                WORK_POLE.set(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE);
            }
        }
        GOALS.blend(side, w, WORK_WRIST, WORK_SHOULDER, WORK_POLE, oriented ? WORK_HAND : null, hinted);
    }

    @Nullable
    private static PlayerModel<AbstractClientPlayer> playerModel(AbstractClientPlayer p) {
        return Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer r
                ? r.getModel() : null;
    }

    private static void arms(AbstractClientPlayer p, Matrix4f base, int light) {
        PlayerArms arms = PlayerArms.get();
        if (arms == null || playerModel(p) == null) return;
        arms.submit(base, light, ViewObservers.get().tint(ViewObserver.Part.REST), p);
    }

    /** World zoom (configured FOV); hand projection = this frame's world FOV. */
    public static void onFov(ViewportEvent.ComputeFov e) {
        boolean spectating = SpectateView.target() != null;
        if (LocalGun.held() == null && !spectating) {
            return;
        }
        if (e.usedConfiguredFov()) {
            // A spectated gun is drawn at the world's FOV as it is (no sight zoom is replayed for it).
            e.setFOV(spectating ? e.getFOV() : e.getFOV() / LocalGun.zoom((float) e.getPartialTick()));
            worldFov = (float) e.getFOV();
        } else {
            e.setFOV(worldFov);
            handFov = worldFov;
        }
    }

    private static final HandTouch HAND_TOUCH = new HandTouch();
    private static final HandTouch.In TOUCH_IN = new HandTouch.In();
    private static final Touch TOUCH_POINTS = new Touch();

    /** {@link HandTouch} decision for this frame ({@code m}: drawn gun for the arms) -> {@link GunRig#touch}. */
    private static void touch(GunFrame f, GunDef def, GunState s, GunRig rig, float now, float pt, Matrix4f m) {
        GunAnimator host = f.animator();
        GunAnimator ua = f.underAnimator();
        HandTouch.In in = TOUCH_IN;
        in.hold = host.underMotions() ? 0 : f.underHold();
        in.reach = ua == null ? 0 : ua.reach(now, GunAnimator.FADE_S);
        in.stepFraction = ua == null ? 0 : ua.stepFraction(now);
        in.action = ua == null ? null : ua.action(now);
        in.underClipped = host.underMotions() && host.clipped(now);
        in.nvg = NvgClient.reach(pt);
        in.flip = SightControl.flipWeight(now);
        in.sightWeight = SightControl.touchWeight(now);
        in.grab = AIMS.grab;
        in.grabValid = AIMS.grabValid;
        TOUCH_POINTS.set(def, s, rig, m);
        HAND_TOUCH.solve(in, TOUCH_POINTS);
        rig.touch(0, HAND_TOUCH.at[0], HAND_TOUCH.weight[0]);
        rig.touch(1, HAND_TOUCH.at[1], HAND_TOUCH.weight[1]);
    }

    /** Goal sources on this frame's posed nodes. */
    private static final class Touch implements HandTouch.Points {
        private static final Vector3f[] PATH_POINTS = new Vector3f[LauncherHands.Point.values().length];
        /** Vest pocket below GRIP_RIGHT, gun model metres (+Y up, +Z back). */
        private static final Vector3fc POUCH = new Vector3f(0.06F, -0.28F, 0.08F);

        static {
            Arrays.setAll(PATH_POINTS, i -> new Vector3f());
        }

        private GunDef def;
        private GunState s;
        private GunRig rig;
        private Matrix4f m;

        void set(GunDef def, GunState s, GunRig rig, Matrix4f m) {
            this.def = def;
            this.s = s;
            this.rig = rig;
            this.m = m;
        }

        @Override
        public boolean launcherHold() {
            return MountRender.launcherHold(s);
        }

        @Override
        public boolean underGrip(RigRole role, Vector3f out) {
            List<Slot> path = Underbarrel.selected(s);
            if (path == null || !Tree.mount(s.attachments(), path).def().semanticRig().has(role)
                    || !MountRender.under(def, s, rig.palette, UNDER_NODE, role)) {
                return false;
            }
            UNDER_NODE.getTranslation(out);
            return true;
        }

        @Override
        public boolean magHold(Vector3f out) {
            int slot = rig.roleSlot(RigRole.MAG_SOCKET);
            if (slot < 0) return false;
            MountRender.magHold(rig.palette[slot], def.metresPerUnit(), out);
            return true;
        }

        /** {@code trigger} = path start; points TRIGGER, POUCH, GRAB + BREECH (slide), MUZZLE. */
        @Override
        public boolean launcherPath(Vector3fc trigger, @Nullable GunAction action, float fraction, Vector3f out) {
            int grip = rig.roleSlot(RigRole.GRIP_RIGHT);
            if (grip < 0) return false;
            PATH_POINTS[LauncherHands.Point.TRIGGER.ordinal()].set(trigger);
            rig.palette[grip].getTranslation(PATH_POINTS[LauncherHands.Point.POUCH.ordinal()])
                    .fma(1 / def.metresPerUnit(), POUCH);
            boolean slide = underGrip(RigRole.GRAB, PATH_POINTS[LauncherHands.Point.GRAB.ordinal()])
                    && underGrip(RigRole.EJECT, PATH_POINTS[LauncherHands.Point.BREECH.ordinal()]);
            if (!underGrip(RigRole.MUZZLE, PATH_POINTS[LauncherHands.Point.MUZZLE.ordinal()])) return false;
            return LauncherHands.at(action, slide, fraction, PATH_POINTS, out);
        }

        @Override
        public boolean underGrab(boolean pump, Vector3f out) {
            if (!(pump ? MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.PUMP_GRAB, RigRole.GRAB)
                    : MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.GRAB))) {
                return false;
            }
            UNDER_NODE.getTranslation(out);
            return true;
        }

        @Override
        public boolean sight(Vector3f out) {
            List<Slot> path = SightControl.touchPath();
            if (path == null) return false;
            List<Sights.Sight> list = SightControl.list(def, s);
            int skip = list.getFirst().path() == null ? 1 : 0;
            for (int i = 0; i < list.size(); i++) {
                if (path.equals(list.get(i).path())) {
                    int k = i - skip;
                    if (k < 0 || k >= AIMS.count) return false;
                    AIMS.frames[k].getTranslation(out);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void brow(Vector3f out) {
            NVG_VIEW.set(BASE_INVERSE).mul(m).invertAffine().transformPosition(NvgHand.BROW, out);
        }
    }

    /** {@link HelpingHands#goal} in view space; false => none. */
    static boolean helpGoal(LocalPlayer p, float pt, Vector3f out) {
        Vec3 at = HelpingHands.goal(p, pt);
        if (at == null) {
            return false;
        }
        Camera cam = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 d = at.subtract(cam.getPosition());
        cam.rotation().conjugate(HELP_TURN).transform(out.set((float) d.x, (float) d.y, (float) d.z));
        out.z = Math.min(out.z, -HELP_NEAR);
        return true;
    }

    /** Fist past the wrist, m: stays on the grip when the forearm is stretched. */
    private static final float FIST = 0.05F;

    /**
     * Hand out of reach: the solver slid the shoulder toward it, the sleeve's cut end into view (vertical FOV 110). Whole
     * arm back to {@code joint} (behind the eye), the forearm drawn longer to the hand: sleeve stays off screen.
     */
    static void rootArm(Matrix4f upper, Matrix4f lower, Vector3fc joint, Vector3fc wrist, PlayerArms.Lengths lengths) {
        float slid = wrist.distance(joint) - (lengths.upper() + lengths.forearm()) * ArmViewPose.MAX_REACH;
        if (slid <= 0) return;
        Vector3f back = new Vector3f(joint).sub(wrist).normalize(slid);
        Vector3f elbow = lower.getTranslation(new Vector3f()).add(back);
        Vector3f along = new Vector3f(wrist).sub(elbow);
        Quaternionf turn = new Quaternionf().rotationTo(lower.transformDirection(new Vector3f(0, 1, 0)), along);
        upper.translateLocal(back);
        lower.setTranslation(0, 0, 0).rotateLocal(turn).setTranslation(elbow)
                .scale(1, (along.length() + FIST) / (lengths.forearm() + FIST), 1);
    }

    /** {@code goal} out of the arm's reach -> toward the eye until in it: same screen point, shoulder stays off screen. */
    static Vector3f withinReach(Vector3f goal, Vector3fc shoulder, PlayerArms.Lengths lengths) {
        float reach = (lengths.upper() + lengths.forearm()) * ArmViewPose.MAX_REACH;
        if (goal.distanceSquared(shoulder) <= reach * reach) {
            return goal;
        }
        float a = goal.lengthSquared(), b = goal.dot(shoulder), c = shoulder.lengthSquared() - reach * reach;
        return goal.mul((b + (float) Math.sqrt(b * b - a * c)) / a);
    }
}
