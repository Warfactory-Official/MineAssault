package com.wf.mineassault.view;

import com.wf.mineassault.view.debug.ViewProbe;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import com.wf.wflib.sight.api.client.SightAlign;
import com.wf.wflib.magazine.api.PlayerRounds;

import com.wf.wflib.view.api.PlayerArms;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.wf.wflib.belt.api.BeltChain;
import com.wf.wflib.cam.api.client.FeedPass;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.mineassault.fx.client.LaserRender;
import com.wf.mineassault.fx.client.WeaponLights;
import com.wf.mineassault.attach.WeaponLight;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.norwood.ahf.stance.AhfStance;
import net.minecraft.core.Direction;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.fire.Zeroing;
import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.RigNode;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.fx.client.MuzzleFx;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.gun.CycleRate;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MassProperties;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.gun.Weights;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector2f;
import org.joml.Vector4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.wf.mineassault.view.debug.BarrelProbe;
import com.wf.mineassault.view.debug.ClipCheck;
import com.wf.mineassault.view.debug.ViewmodelTrace;
import com.wf.wflib.nvg.api.client.NvgClient;
import com.wf.wflib.nvg.api.client.NvgHand;
import java.util.Arrays;

/**
 * First-person gun: {@link RenderHandEvent} main hand cancelled, gun submitted to GemRender's HAND pass (flushed at
 * the tail of {@code renderHandsWithItems}), player arms solved onto the grips ({@link ArmViewPose}). One metric weapon pose
 * ({@link WeaponPose}) per frame, hand projection = world FOV with its own planes ({@link WeaponPose#handProjection},
 * world bob kept); shots leave its muzzle ({@link #shotOrigin}).
 */
public final class ViewmodelRenderer {
    /**
     * Wall: pull back along the gun axis up to {@link #PULL_MAX} m, then tilt down over {@link #TILT_SPAN} m more; drawn
     * tilt capped on screen ({@link WeaponPose#tiltCap}).
     */
    static final float PULL_MAX = 0.3F, TILT_SPAN = 0.3F, TILT_MAX_DEG = 60, WALL_MARGIN = 0.04F, WALL_TAU_S = 0.05F;

    /**
     * Pistol hold: no palm to wrap the grip => folded elbows read broken; arm kept this near straight (fraction of its
     * length), shoulder moved back instead. Not anatomical; reads right in view. Lowered by the recoil kick's
     * rearward travel => elbows absorb the kick, shoulder stays.
     */
    static final float PISTOL_REACH = 0.92F;
    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    private static final GunAnimator.Sample UNDER_SAMPLE = new GunAnimator.Sample();
    @Nullable
    private static UnderbarrelRig underRig;
    private static final Matrix4f UNDER_NODE = new Matrix4f();
    /** Harness toggle: false => bipod layer off (legs drawn = on/off pixel diff). */
    static boolean bipodLayer = true;
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector4f P = new Vector4f();
    private static final Matrix4f BASE_INVERSE = new Matrix4f();
    private static final Matrix4f ARM_VIEW = new Matrix4f();
    private static final Quaternionf ARM_DRAWN_ROTATION = new Quaternionf();
    private static final Vector3f ARM_DIRECTION = new Vector3f();
    /** Solved first-person arms this frame, base view space m; [right, left]. */
    public static final Vector3f[] ARM_SHOULDER = {new Vector3f(), new Vector3f()};
    public static final Vector3f[] ARM_ELBOW = {new Vector3f(), new Vector3f()};
    static final Vector3f[] ARM_WRIST = {new Vector3f(), new Vector3f()};
    private static final Matrix4f ARM_UPPER = new Matrix4f(), ARM_LOWER = new Matrix4f();
    private static final Vector3f[] ARM_POLE = {new Vector3f(), new Vector3f()};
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
    private static final Matrix4f MAG_POSE = new Matrix4f();
    private static final Matrix4f MAG_MOUNT_INV = new Matrix4f();
    private static final Matrix4f DROP_POSE = new Matrix4f();
    private static final Vector3f DROP_SCALE = new Vector3f();
    private static final Matrix4f HANDLING_MAG_POSE = new Matrix4f();
    private static final Matrix4f HANDLING_IDENTITY = new Matrix4f();
    private static final Matrix4f TURN_TRANSFORM = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();
    private static final HandlingInertia HANDLING = new HandlingInertia();
    private static final TurnInertia TURN_INERTIA = new TurnInertia();
    private static volatile float serverTurnInertiaMultiplier = 1.0F;
    private static final Vector2f TURN_LAG = new Vector2f();
    private static final Quaternionf TURN_QUAT = new Quaternionf();
    private static final Vector3f HANDLING_PIVOT_MODEL = new Vector3f();
    private static final Vector3f HANDLING_PIVOT_METERS = new Vector3f();
    private static final Vector3f HANDLING_PIVOT_VIEW = new Vector3f();
    private static final float[] SHAKE_DEG = new float[3];
    private static final float[] FOLLOW_DEG = new float[2];
    /** View-space camera shake of the last drawn hand frame ({@code parts.camera}); frame counter it was set in. */
    private static final Quaternionf SHAKE = new Quaternionf();
    private static final Quaternionf Q = new Quaternionf();
    private static final BeltView BELT = new BeltView();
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
    private static final Vector3f TOUCH = new Vector3f();
    private static final Matrix4f NVG_VIEW = new Matrix4f();
    private static final SightAlign ALIGN = new SightAlign();
    /** This frame's {@link GunRig#reference} / {@link GunRig#referenceEmpty}, by the animator's base. */
    private static Matrix4f[] reference;
    private static final Matrix4f[] FRAME = {new Matrix4f(), new Matrix4f()};
    private static final boolean[] AIM = new boolean[2];
    private static final float[] CANT = new float[2];
    private static float swayAction = 1;
    private static float swayAt;
    private static float swayWalk;
    private static final float[] SWAY_GAIT = {1, 0, 0};
    private static final float[] STRESS_GAIT = {1, 0, 0};
    private static final Vector3f SWING = new Vector3f();

    // Weapon pose inputs ({@link #prepare}): full-ADS placement, its butt, pocket; def + frame prepared for.
    private static final Matrix4f ALIGNED = new Matrix4f();
    private static final Matrix4f P_ADS = new Matrix4f();
    private static final Vector3f BUTT_ADS = new Vector3f();
    private static final Vector3f HIP_GRIP_ADS = new Vector3f();
    private static final Matrix4f MUZZLE_FRAME = new Matrix4f();
    private static boolean pistolHold;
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
     * (0 none), behind m (-1 none)}}; cut only while {@link ViewProbe#barrelOn} (harness).
     */
    public static final float[] CLEAR = new float[8];
    /** Line-of-sight blocker search depth from the eye, m. */
    private static final float BLOCK_NEAR = 0.05F;
    private static final int[] NO_HIDE = new int[0];
    private static final Matrix4f HAND_PROJ = new Matrix4f();
    /** Level projection of this frame (hurt, bob, nausea, zoom in it); frame it was captured in. */
    private static final Matrix4f WORLD_PROJ = new Matrix4f();
    private static long worldProjFrame = -1;
    @Nullable
    private static GunDef preparedDef;
    private static long preparedFrame = -1;
    private static final WeaponPose POSE = new WeaponPose();
    private static final WeaponPose SHOT_POSE = new WeaponPose();
    /** This frame's weapon pose, gun model -> view space, metres (unscaled). */
    private static final Matrix4f X = new Matrix4f();
    private static final Matrix4f XS = new Matrix4f();
    private static final Matrix4f INV = new Matrix4f();
    /** Frame offset rotation: total (barrel), sway + deadzone (about the butt), recoil lead (about the eye). */
    private static final Quaternionf QOFF = new Quaternionf();
    private static final Quaternionf QAIM = new Quaternionf();
    private static final Quaternionf QREC = new Quaternionf();
    private static final Quaternionf QA = new Quaternionf();
    private static final Quaternionf QR = new Quaternionf();
    private static final float[] LEAD = new float[2];
    private static final Quaternionf QS = new Quaternionf();
    private static final Quaternionf QZ = new Quaternionf();
    private static final Vector3f SWAY = new Vector3f();
    private static final Vector3f WALK_SHIFT = new Vector3f();
    private static final Vector3f KICK = new Vector3f();
    private static final Matrix4f ROLL = new Matrix4f(), LEAD_DROP = new Matrix4f();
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
    private static final Vector3f V = new Vector3f();
    private static final Vector3f W = new Vector3f();
    private static final float[] BOX = new float[6];
    /** Pose stack after the vanilla lag undo: {@code frustum^-1 * hurt * bob}. */
    private static final Matrix4f BASE = new Matrix4f();
    private static float pull;
    /** Wall tilt wanted (blocks shots), drawn ({@code <= tilt}); frame {@link #wall} last ran. */
    private static float tilt;
    private static float tiltDrawn;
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
     * valid while {@link ViewProbe#muzzleValid}.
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
    /** Harness ({@link ViewProbe#barrelOn}): muzzle as rasterized (submitted matrix), window px. */
    public static final float[] MUZZLE_DRAWN_PX = new float[2];
    public static final float BEHIND = -1e6F;

    private ViewmodelRenderer() {
    }

    /**
     * Hand event is skipped in third person, F1, sleeping => muzzle cleared per frame, set only by a drawn hand; wall
     * state dropped after a frame without one.
     */
    public static void onFrame(RenderFrameEvent.Pre e) {
        NodePoints.begin();
        MountRender.animate(null, null);
        ViewProbe.PROBE.muzzleValid = false;
        CROSS[2] = 0;
        if (wallFrame != frame) {
            pull = tilt = tiltDrawn = 0;
        }
        frame++;
    }

    @Nullable
    public static BeltChain beltChain() {
        return BELT.chain();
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
        }
        if (shake(SHAKE_DEG)) {
            e.setYaw(e.getYaw() - SHAKE_DEG[0]);
            e.setPitch(e.getPitch() - SHAKE_DEG[1]);
            e.setRoll(e.getRoll() - SHAKE_DEG[2]);
        }
    }

    /** What this hand pass draws from ({@link LocalView} or the spectated player's {@link SpectateView}). */
    private static ViewSource src = LocalView.INSTANCE;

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
            DirectRenderer.flush(DirectPass.HAND);
        }
    }

    /** One hand pass; true when the gun is ours to draw (vanilla's hand is then cancelled). */
    private static boolean draw(InteractionHand hand, PoseStack poseStack, float pt, int light) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer local = mc.player;
        // A spectator's camera sits on another player: that player's gun, from the events and state they replicate.
        AbstractClientPlayer p = SpectateView.target() != null ? SpectateView.target() : local;
        src = p == local ? LocalView.INSTANCE : SpectateView.INSTANCE;
        GunItem held = src.held();
        ItemStack holstered = src.holstered();
        if (p == null || held == null) {
            return false;
        }
        // Hotbar change between ticks: the equipped slot keeps drawing until LocalGun's tick starts the takedown.
        ItemStack stack = holstered != null ? holstered : src.equipped(p);
        boolean draw = stack.getItem() == held;
        if (!draw && !(p.getMainHandItem().getItem() instanceof GunItem)) {
            return false;
        }
        if (hand == InteractionHand.OFF_HAND || !draw) {
            return true;
        }
        GunDef def = held.def();
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = src.animator();
        if (rig == null || anim == null) {
            return true;
        }
        long t0 = System.nanoTime();
        float now = src.now(pt);
        float ads = ViewmodelMath.ease(src.ads(pt));
        float sprint = ViewmodelMath.ease(src.sprint(pt));
        GunState s = src.state(stack);

        anim.stride(src.stride(pt));
        anim.sample(now, ads, SAMPLE);
        anim.layers(bipodLayer ? ViewmodelMath.ease(src.bipod(pt)) : 0, src.selector(pt), sprint,
                src.triggerHeld(), now, SAMPLE);
        if (s.attachments() != fitted || rig != fittedRig) {
            fitted = s.attachments();
            fittedRig = rig;
            placed = PlacementNodes.of(def, s, rig.table);
        }
        long p0 = System.nanoTime();
        MagRef mag = s.mag().orElse(null);
        boolean reloading = SAMPLE.action != null && GunAnimator.reloading(SAMPLE.action);
        // UNLOAD clip ended locally, server's mag-clear not synced yet: predict empty rather than snap to seated.
        if (mag != null && !reloading && src.unloadPending()) {
            mag = null;
        }
        boolean swapping = !reloading && src.swapPending();
        int dropSlot = rig.roleSlot(RigRole.MAG_DROP);
        MagRig dropRig = reloading && mag != null && src.incoming() != null && dropSlot >= 0
                && rig.hasMotionChannel(SAMPLE.clip, MotionChannel.MAGAZINE_DROP) ? GunModels.magRig(rig, mag.def()) : null;
        MagDraw md = MagDraw.of(def, mag == null ? null : mag.def(), mag == null ? 0 : mag.contents().total(),
                mag == null ? 0 : mag.half(), src.incoming(), reloading || swapping,
                dropRig != null || swapping || MagDraw.inStep(SAMPLE.action));
        boolean showMag = GunAnimator.showsMag(md != null, SAMPLE.action);
        MagRig magRig = md != null && showMag && md.modelled() ? GunModels.magRig(rig, md.def()) : null;
        boolean shownIncoming = md != null && md.incoming();
        int rounds = shownIncoming ? md.rounds() : mag != null ? mag.live()
                : GunLogic.internalFeed(def) ? s.internal().total() : 0;
        int capacity = shownIncoming ? md.def().capacity() : mag != null ? mag.def().capacity()
                : def.feed() instanceof GunDef.Feed.Internal in ? in.capacity() : 0;
        // Internal load playing => the incoming round shown (its clip keys time the insertion).
        boolean loading = mag == null && rounds < capacity
                && (SAMPLE.action == GunAction.LOAD_START || SAMPLE.action == GunAction.LOAD_LOOP);
        ResourceLocation incomingRound = loading
                ? new PlayerRounds(p).first(d -> GunLogic.acceptsRound(def, d)) : null;
        // HELD_ROUND carries the incoming round itself => round nodes count the fed ones only
        int shownRounds = rounds + (incomingRound != null && rig.roleSlot(RigRole.HELD_ROUND) < 0 ? 1 : 0);
        boolean[] heldRounds = mag == null ? HeldRounds.of(rig, s.internal(), shownRounds, incomingRound) : null;
        long parts = System.nanoTime() - p0;
        rig.grip(GunPoser.grip(def, s));
        rig.under(GunPoser.armed(def, s, GunModels::skeleton));
        // MW: a drawn magazine model's rounds replace the gun's bulletModel_ nodes.
        rig.pose(SAMPLE, placed, md == null ? null : rig.magNodes.get(md.def().id()),
                magRig == null ? shownRounds : 0, capacity - rounds, heldRounds);
        float shoulder = AhfStance.shoulder(p, pt);
        boolean leftArms = shoulder > ShoulderSwap.ARMS;
        rig.mirrorMotion(leftArms, false, SAMPLE);
        if (magRig != null) {
            SemanticMount.seat(rig.palette[rig.roleSlot(RigRole.MAG_SOCKET)],
                    magRig.mountFrame(), def.metresPerUnit(), md.def().metresPerUnit(), MAG_POSE, MAG_MOUNT_INV);
        }
        if (dropRig != null && rig.palette[dropSlot].getScale(DROP_SCALE).x > 1e-6F) {
            SemanticMount.seat(rig.palette[dropSlot], dropRig.mountFrame(), def.metresPerUnit(),
                    mag.def().metresPerUnit(), DROP_POSE, MAG_MOUNT_INV);
        } else {
            dropRig = null;
        }
        float hinge = SightControl.hinge(s, now);
        animateUnder(s, rig, now);
        MountRender.draw(def, s, hinge, rig.palette, null, 0, 0, DirectPass.HAND, AIMS);
        prepare(def, s, rig, anim, now);
        ironsObstructed(def, s, rig);

        Matrix4f m = VIEW.set(poseStack.last().pose());
        if (p == local) {
            counterVanilla(local, pt, m);
        }
        BASE.set(m);
        boolean bobView = mc.options.bobView().get();
        float walk = p.walkDist + (p.walkDist - p.walkDistO) * pt;
        float bob = Mth.lerp(pt, p.oBob, p.bob);
        float swayDt = Mth.clamp(now - swayAt, 0, 0.25F);
        swayAction = ViewBob.approach(swayAction, ViewBob.actionTarget(SAMPLE.action), swayDt);
        swayWalk = ViewBob.settle(swayWalk, bob, swayDt);
        ViewBob.gait((float) (p.getX() - p.xo), (float) (p.getZ() - p.zo), p.getYRot(), swayDt, SWAY_GAIT);
        if (ClipCheck.on()) {
            float stress = now * 2 * ClipCheck.STRESS_HZ;
            ViewBob.sway(stress, 1, 1, STRESS_GAIT, SWAY);
            ViewBob.swing(stress, 1, 1, STRESS_GAIT, SWING);
        } else {
            float swayAmp = ViewBob.amplitude(bobView, swayWalk, ads, swayAction, src.stanceFactor());
            ViewBob.sway(walk, swayAmp, sprint, SWAY_GAIT, SWAY);
            ViewBob.swing(walk, swayAmp, sprint, SWAY_GAIT, SWING);
        }
        SWAY.add(src.kick(pt, KICK)).add(src.walkShift(pt, WALK_SHIFT));
        src.offset(mc, pt, OFFSET);
        Camera cam = mc.gameRenderer.getMainCamera();
        src.lead(LEAD);
        offsets(cam.getYRot(), cam.getXRot(), cam.getRoll(), p.getViewYRot(pt), p.getViewXRot(pt),
                AhfStance.cameraRoll(p, pt), OFFSET, LEAD, QOFF, QAIM, QREC);
        long w0 = System.nanoTime();
        wall(p, cam, def, s, rig, ads, sprint, w0);
        swayAt = now;
        float posedSprint = def.sprint().driven() && SAMPLE.sprintClip != null
                ? sprint * (1 - Math.min(1, SAMPLE.sprintWeight)) : sprint;
        if (shoulder > 0) {
            REST_POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, ads, posedSprint,
                    pull, tiltDrawn, NO_SWAY, NO_TURN, NO_TURN, rig.buttNode >= 0, REST_X);
            REST_X.mul(ShoulderSwap.plane(P_ADS, ads, rig.bore(), MIRROR_PLANE));
        }
        POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET,
                ads, posedSprint, pull, tiltDrawn, SWAY, QAIM, QREC, rig.buttNode >= 0, X);
        float roll = src.kickRoll(pt);
        if (roll != 0) {
            WeaponPose.roll(X, POCKET, ads, roll, ROLL);
        }
        float lead = DrawLead.weight(anim.drawProgress(now));
        if (lead > 0) {
            float drop = DrawLead.drop(def, s, rig, magRig, MAG_POSE, hinge, X,
                    (float) Math.tan(ViewmodelMath.rad(handFov) / 2));
            X.mulLocal(LEAD_DROP.translation(0, -lead * drop, 0));
        }
        var win = mc.getWindow();
        ViewProbe.PROBE.handNear = WeaponPose.handNear(adsCut, pull, ads);
        WeaponPose.handProjection(handFov, (float) win.getWidth() / win.getHeight(), ViewProbe.PROBE.handNear, HAND_PROJ);
        m.set(BASE).mul(X);
        if (SWING.lengthSquared() > 0 && rig.handlingPivot(pistolHold, HANDLING_PIVOT_MODEL)) {
            WeaponPose.swing(m, m.transformPosition(HANDLING_PIVOT_MODEL, HANDLING_PIVOT_VIEW), SWING.x, SWING.y, ROLL);
        }
        applyTurnInertia(m, def, s, rig, md, magRig);
        BASE.invertAffine(BASE_INVERSE);
        Matrix4f armGun = m;
        if (shoulder > 0) {
            ShoulderSwap.pose(SWAP.set(BASE_INVERSE).mul(m), REST_X, shoulder);
            m.set(BASE).mul(SWAP);
            ShoulderSwap.pose(X, REST_X, shoulder);
            if (leftArms) armGun = ARM_GUN.set(BASE).mul(ShoulderSwap.mirror(SWAP_ARMS.set(SWAP), MIRROR_PLANE));
        }
        touch(def, s, rig, now, pt, armGun);
        rig.resolveArmTargets(ARM_VIEW.set(BASE_INVERSE).mul(armGun), SAMPLE);
        solveArms(rig, armGun, m, ads, leftArms);
        if (mc.level != null) {
            ViewmodelTrace.frame(def, s, rig, SAMPLE, stack, mc.level, ads, sprint, pull, tiltDrawn, worldFov,
                    cam.getYRot(), cam.getXRot(), cam.getRoll(), win.getWidth(), win.getHeight(), P_ADS, X, BASE, m,
                    POCKET, HIP_GRIP_ADS, hipGripSource,
                    pistolHold, CLEAR, src.unloadPending());
        }
        RenderSystem.setProjectionMatrix(HAND_PROJ, VertexSorting.DISTANCE_TO_ORIGIN);
        DRAWN_X.set(BASE).invertAffine().mul(m);
        NodePoints.pose(pistolHold, hipGripSource, POCKET, POSE.pivot, POSE.butt, BASE,
                DRAW.set(m).mul(X.invertAffine(INV_X)));
        NodePoints.capture("gun", rig.table, rig.palette, m);
        NodePoints.captureSemantic("gun", rig.semantic, rig.palette, m);
        NodePoints.captureHandTargets(rig.palette, m, rig.playerArmMotionTargetSlot(0),
                rig.playerArmMotionTargetSlot(1));
        long pose = System.nanoTime() - w0;

        DirectRenderer.submit(rig.model, rig.palette, rig.morphs, m, light, OverlayTexture.NO_OVERLAY,
                ClipCheck.tint(ClipCheck.GUN), DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
        HeldRounds.draw(rig, heldRounds, incomingRound, m, light, DirectPass.HAND);
        p0 = System.nanoTime();
        if (dropRig != null) {
            dropRig.pose(mag.contents().total());
            DRAW.set(m).mul(DROP_POSE);
            DirectRenderer.submit(dropRig.model, dropRig.palette, dropRig.morphs, DRAW, light, OverlayTexture.NO_OVERLAY,
                    ClipCheck.tint(ClipCheck.REST), DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
        }
        if (magRig != null) {
            magRig.pose(md.rounds());
            DRAW.set(m).mul(MAG_POSE);
            DirectRenderer.submit(magRig.model, magRig.palette, magRig.morphs, DRAW, light, OverlayTexture.NO_OVERLAY,
                    ClipCheck.tint(ClipCheck.REST), DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
            NodePoints.capture("mag", magRig.model.layout().nodeTable(), magRig.palette, DRAW);
            NodePoints.captureSemantic("mag", magRig.semantic, magRig.palette, DRAW);
        }
        BELT.draw(md == null ? null : md.def(), rig, magRig, MAG_POSE, m, rounds, CycleRate.nominal(def, s), SAMPLE.action, SAMPLE.clip,
                SAMPLE.time, cam, now, light,
                BELT_CLIP.set(HAND_PROJ).mul(RenderSystem.getModelViewMatrix()), Float.NaN, DirectPass.HAND, true);
        camera(rig, m);
        ViewProbe.PROBE.partsNanos += parts + System.nanoTime() - p0;
        MountRender.deploy(bipodLayer ? ViewmodelMath.ease(src.bipod(pt)) : 0);
        MountRender.draw(def, s, hinge, rig.palette, m, light, OverlayTexture.NO_OVERLAY, DirectPass.HAND, null);
        MountRender.deploy(0);
        underRound(p, def, s, rig, m, light, now);
        if (WeaponLight.laserShows(def.parts().laser() != null, def.parts().flashlight() != null, s)) {
            LaserRender.emit(rig.semantic, rig.palette, DRAWN_X, def.parts().laser(), true, p);
        }
        laserState = s;
        LASER_BASE.set(DRAWN_X);
        MountRender.visit(def, s, hinge, rig.palette, LASERS);
        if (WeaponLight.shining(def, s)) {
            if (def.parts().flashlight() != null) {
                WeaponLights.view(rig.semantic, rig.palette, DRAWN_X, def.parts().flashlight());
            }
            MountRender.visit(def, s, hinge, rig.palette, FLASHLIGHTS);
        }
        PipScope.hand(def, s, rig, m, now, AIMS);
        Reticle.hand(def, s, rig, m, AIMS, REF_AIMS, ads, handFov, now);
        muzzleFrame(def, s, rig.palette, MUZZLE_FRAME);
        MUZZLE.set(X).mul(MUZZLE_FRAME);
        MUZZLE_DRAWN.set(DRAWN_X).mul(MUZZLE_FRAME);
        ViewProbe.PROBE.muzzleValid = true;
        if (ViewProbe.PROBE.barrelOn) {
            project(P.set(DRAW.set(m).mul(MUZZLE_FRAME).getTranslation(TIP), 1), MUZZLE_DRAWN_PX);
        }
        arms(p, BASE, light);
        BUTT_VIEW.set(POSE.butt);
        screen(BUTT_VIEW, BUTT_PX);
        barrel(X, V);
        MUZZLE.getTranslation(MUZZLE_VIEW);
        screen(MUZZLE_VIEW, MUZZLE_PX);
        Vec3 muzzle = toWorld(cam, MUZZLE_DRAWN.getTranslation(TIP));
        Vec3 eject = MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.EJECT)
                ? toWorld(cam, DRAW.set(DRAWN_X).mul(UNDER_NODE).getTranslation(TIP))
                : rig.eject < 0 ? null
                : toWorld(cam, DRAW.set(DRAWN_X).mul(rig.palette[rig.eject]).getTranslation(TIP));
        Vector3f out = cam.rotation().transform(DRAW.transformDirection(TIP.set(1, 0, 0)).normalize());
        Vector3f dir = cam.rotation().transform(W.set(V));
        MuzzleFx.drawn(p, def, s, muzzle, eject, new Vec3(dir.x, dir.y, dir.z), new Vec3(out.x, out.y, out.z), pt);
        long c0 = System.nanoTime();
        if (p == local) {
            crosshair(local, def, s, pt, cam, sprint, ads);
        } else {
            CROSS[2] = -1;
        }
        ViewProbe.PROBE.poseNanos += pose + System.nanoTime() - c0;
        if (muzzle != null && ViewProbe.PROBE.barrelOn) {
            Vector3f d = cam.rotation().transform(W.set(V));
            BarrelProbe.drawn(muzzle, new Vec3(d.x, d.y, d.z));
        }
        MountRender.animate(null, null);
        ViewProbe.PROBE.handNanos += System.nanoTime() - t0;
        ViewProbe.PROBE.handFrames++;
        return true;
    }

    /**
     * Underbarrel posed for this hand pass + last frame's {@link #aperture}: motion family => fitted, by the host
     * {@link #SAMPLE}; else armed, by {@link LocalGun#underAnimator}. Model not loaded => rest.
     */
    private static void animateUnder(GunState s, GunRig rig, float now) {
        GunAnimator ua = src.underAnimator();
        List<Slot> path = Underbarrel.path(s.attachments());
        AttachmentDef a = path == null ? null : Tree.mount(s.attachments(), path).def();
        boolean motions = a != null && a.weapon().animationFamily() != null;
        GemRenderGltfModel model = motions || a != null && ua != null ? GunModels.model(a.display().model()) : null;
        if (model == null) {
            underPosed = null;
            return;
        }
        if (underRig == null || underRig.model != model || underRig.weapon != a.weapon()) {
            underRig = new UnderbarrelRig(model, a.weapon(), a.semanticRig());
        }
        MountRender.animate(path, underRig.pose(motions ? SAMPLE : ua.sample(now, 0, UNDER_SAMPLE), aperture, rig,
                s.under()));
        underPosed = underRig;
        underUnit = a.metresPerUnit(rig.def.metresPerUnit());
    }

    /** {@link #animateUnder}'s rig this pass; null => none. */
    @Nullable
    private static UnderbarrelRig underPosed;
    private static float underUnit;
    private static final Matrix4f UNDER_FRAME = new Matrix4f();
    private static final Matrix4f HELD = new Matrix4f();

    /**
     * Round in the armed underbarrel's HELD_ROUND while a clip keys it: loading => the next one from the inventory,
     * else its own top round.
     */
    private static void underRound(AbstractClientPlayer p, GunDef def, GunState s, GunRig rig, Matrix4f m, int light,
                                   float now) {
        if (underPosed == null || !underPosed.heldRound(HELD)
                || MountRender.underFrame(def, s, rig.palette, UNDER_FRAME) == null) {
            return;
        }
        Underbarrel.Armed armed = Underbarrel.armed(def, s);
        GunAction act = src.underAnimator() == null ? null : src.underAnimator().action(now);
        ResourceLocation round = act == GunAction.LOAD_START || act == GunAction.LOAD_LOOP
                ? new PlayerRounds(p).first(d -> GunLogic.acceptsRound(armed.def(), d))
                : !armed.state().internal().isEmpty() ? armed.state().internal().at(0)
                : armed.state().chamber().orElse(null);
        if (round != null) {
            HeldRounds.underbarrel(round, m, UNDER_FRAME.mul(HELD), underUnit, light, DirectPass.HAND);
        }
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

    /** View-space point -> window px through this frame's hand projection (world's); {@link #BEHIND} at or behind the eye. */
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
     * (camera bob + hurt tilt: the world's camera); shots blocked ({@link #blocked}) => hidden ({@code CROSS[2] = -1}).
     */
    private static void crosshair(LocalPlayer p, GunDef def, GunState s, float pt, Camera cam, float sprint, float ads) {
        if (blocked(sprint, ads)) {
            CROSS[2] = -1;
            return;
        }
        float pitch = p.getViewXRot(pt) + OFFSET[1], yaw = p.getViewYRot(pt) + OFFSET[0];
        Vector3f o = ViewProbe.PROBE.muzzleValid ? cam.rotation().transform(W.set(MUZZLE_VIEW)) : null;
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
        if (worldProjFrame == frame && ViewmodelMath.vanish(WORLD_PROJ, V, win.getWidth(), win.getHeight(), CROSS)) {
            CROSS[2] = 1;
        }
    }

    /** Level projection of the main pass (feed passes skipped): the crosshair's camera. */
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL && !FeedPass.active()) {
            WORLD_PROJ.set(e.getProjectionMatrix());
            worldProjFrame = frame;
        }
    }

    /** {@code Entity.calculateViewVector} in float trig, unit. */
    private static Vector3f look(float pitchDeg, float yawDeg, Vector3f out) {
        float p = ViewmodelMath.rad(pitchDeg), y = ViewmodelMath.rad(yawDeg), c = (float) Math.cos(p);
        return out.set(-(float) Math.sin(y) * c, -(float) Math.sin(p), (float) Math.cos(y) * c);
    }

    /**
     * Wall: butt -> muzzle of the unpulled pose against blocks; overlap + {@link #WALL_MARGIN} => pull back along the
     * gun axis, beyond {@link #PULL_MAX} tilt down; eased ({@link #WALL_TAU_S}). No muzzle => none. Lying: block tops
     * ignored (gun rests on the ground; counted => MG42 prone 30 deg down tilted 55 deg, fire blocked while it eased
     * back, user 2026-12-04).
     */
    private static void wall(AbstractClientPlayer p, Camera cam, GunDef def, GunState state, GunRig rig, float ads, float sprint,
                             long nanos) {
        wallFrame = frame;
        float need = 0;
        muzzleFrame(def, state, reference, MUZZLE_FRAME);
        POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET,
                ads, sprint, 0, 0, SWAY, QAIM, QREC, rig.buttNode >= 0, XS);
        // TODO: ClipContext + Vec3 + BlockHitResult allocated per frame; Level.clip takes no reusable context.
        Vec3 from = toWorld(cam, POSE.butt);
        Vec3 to = toWorld(cam, XS.mul(MUZZLE_FRAME, DRAW).getTranslation(TIP));
        BlockHitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS
                && !(hit.getDirection() == Direction.UP && AhfStance.posture(p).lying())) {
            need = (float) to.distanceTo(hit.getLocation()) + WALL_MARGIN;
        }
        float pullTo = Math.min(need, PULL_MAX);
        float tiltTo = need > PULL_MAX ? TILT_MAX_DEG * Math.min((need - PULL_MAX) / TILT_SPAN, 1) : 0;
        float k = (float) Math.exp(-Mth.clamp((nanos - wallNanos) / 1e9F, 0, 0.25F) / WALL_TAU_S);
        wallNanos = nanos;
        pull = pullTo + (pull - pullTo) * k;
        tilt = tiltTo + (tilt - tiltTo) * k;
        tiltDrawn = 0;
        if (tilt > 1e-3F) {
            POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET,
                    ads, sprint, PULL_MAX, 0, SWAY, QAIM, QREC, rig.buttNode >= 0, XS);
            XS.mul(MUZZLE_FRAME, DRAW).getTranslation(TIP);
            tiltDrawn = Math.min(tilt, WeaponPose.tiltCap(POSE.butt, TIP,
                    1 / RenderSystem.getProjectionMatrix().m11(), TILT_MAX_DEG));
        }
    }

    public static float worldFovNow() {
        return worldFov;
    }

    /**
     * No shots while the barrel is off the aim: wall tilt wanted, or the sprint pose ({@code sprint}, {@code ads}
     * eased) over {@link WeaponPose#OFF_AIM_DEG}.
     */
    public static boolean blocked(float sprint, float ads) {
        return tilt > WeaponPose.OFF_AIM_DEG || WeaponPose.sprintOffAim(sprint, ads) > WeaponPose.OFF_AIM_DEG;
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
        POCKET.set(WeaponPose.pocket(rig.length, rig.buttNode >= 0, pose.hold())).add(HIP_OFFSET);
        HIP_GRIP_ADS.set(BUTT_ADS);
        hipGripSource = "rear fallback";
        if (pistolHold) {
            reference[rig.roleSlot(RigRole.GRIP_RIGHT)].getTranslation(TIP);
            P_ADS.transformPosition(TIP, HIP_GRIP_ADS);
            hipGripSource = rig.semantic.require(RigRole.GRIP_RIGHT).gltfNodeName();
            float push = WeaponPose.PISTOL_ADS_GRIP_DEPTH + HIP_GRIP_ADS.z;
            if (push > 0) {
                P_ADS.translateLocal(0, 0, -push);
                HIP_GRIP_ADS.z -= push;
                BUTT_ADS.z -= push;
                adsCut = adsCut > 0 ? adsCut + push : 0;
            }
        }
        runPivot(rig);
    }

    /**
     * Sprint carry pivot: right elbow solved on the hip pose (no sprint / sway / recoil); pistol, no right grip or arm
     * model => {@link WeaponPose#RUN_PIVOT}.
     */
    private static void runPivot(GunRig rig) {
        PlayerArms arms = PlayerArms.get();
        if (pistolHold || arms == null || !rig.referenceGrip(0, RUN_GRIP)) {
            RUN_PIVOT_VIEW.set(WeaponPose.RUN_PIVOT);
            return;
        }
        PIVOT_POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, WeaponPose.RUN_PIVOT, POCKET, 0, 0, 0, 0,
                RUN_NONE, RUN_STILL, RUN_STILL, rig.buttNode >= 0, RUN_HIP);
        boolean hinted = rig.playerArmHintView(0, RUN_VIEW, RUN_HIP, RUN_HINT);
        RUN_HIP.mul(RUN_GRIP);
        // square, not stance: sprint carry pivot tuned about this elbow
        ArmViewPose.shoulder(false, RUN_SHOULDER);
        ArmViewPose.solve(RUN_HIP.getTranslation(RUN_WRIST), RUN_HIP.getUnnormalizedRotation(RUN_HAND).normalize(),
                RUN_SHOULDER, hinted ? RUN_HINT.sub(RUN_SHOULDER) : ArmViewPose.RIGHT_POLE, hinted, arms.lengths, 0,
                ArmViewPose.MAX_REACH, null, 0, ARM_UPPER, ARM_LOWER, RUN_PIVOT_VIEW);
    }

    /** {@link #CLEAR} row of sight {@code i} ({@link #aligned}; cached). */
    private static float[] clearance(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i) {
        aligned(def, s, rig, list, i, RAW);
        List<Object> key = List.of(rig, reference, s.attachments(), s.magnifier(), s.under(), i,
                ViewProbe.PROBE.barrelOn ? Math.round(worldFov) : 0);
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

    /** Turn lag about the current contact pivot; {@link #turnLag} carries the same angles into the shot. */
    private static void applyTurnInertia(Matrix4f modelToView, GunDef def, GunState state, GunRig rig, MagDraw mag,
                                         MagRig magazineRig) {
        long now = System.nanoTime();
        if (!rig.handlingPivot(pistolHold, HANDLING_PIVOT_MODEL)) {
            TURN_INERTIA.sample(0, 0, now, TURN_LAG);
            return;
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
            HANDLING_MAG_POSE.set(MAG_POSE);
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
        if (ClipCheck.on()) {
            float ph = (now % 10_000_000_000L) / 1_000_000_000F * ClipCheck.STRESS_HZ * Mth.TWO_PI;
            TURN_LAG.set(TurnInertia.MAX_LAG_DEG * Mth.cos(ph), TurnInertia.MAX_LAG_DEG * Mth.sin(ph));
        }
        if (TURN_LAG.lengthSquared() < 1e-6F) return;
        modelToView.transformPosition(HANDLING_PIVOT_MODEL, HANDLING_PIVOT_VIEW);
        TURN_QUAT.rotationXYZ(-ViewmodelMath.rad(TURN_LAG.y), -ViewmodelMath.rad(TURN_LAG.x), 0);
        TURN_TRANSFORM.translation(HANDLING_PIVOT_VIEW).rotate(TURN_QUAT)
                .translate(-HANDLING_PIVOT_VIEW.x, -HANDLING_PIVOT_VIEW.y, -HANDLING_PIVOT_VIEW.z);
        modelToView.mulLocal(TURN_TRANSFORM);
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
     * => cut through it; tube clearance beyond that cut. Harness ({@link ViewProbe#barrelOn}): visible cuts.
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
        if (ViewProbe.PROBE.barrelOn) {
            var win = Minecraft.getInstance().getWindow();
            float tanY = (float) Math.tan(ViewmodelMath.rad(worldFov) / 2), tanX = tanY * win.getWidth() / win.getHeight();
            row[3] = c.cuts(0, Math.max(WeaponPose.HAND_NEAR, cut), tanX, tanY);
        }
        ViewProbe.PROBE.clearRuns++;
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
     * sprint, this frame's wall pull; muzzle on the reference pose. Null => model not loaded.
     */
    @Nullable
    public static Vector3f shotOrigin(LocalPlayer p, GunDef def, GunState s, float ads, float sprint, float[] off,
                                      float[] lead, Vector3f out) {
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = LocalGun.animator();
        if (rig == null || anim == null) {
            return null;
        }
        prepare(def, s, rig, anim, LocalGun.now(0));
        muzzleFrame(def, s, reference, MUZZLE_FRAME);
        float yaw = p.getYRot(), pitch = p.getXRot(), roll = AhfStance.cameraRoll(p, 1);
        offsets(yaw, pitch, roll, yaw, pitch, roll, off, lead, Q, QA, QR);
        float e = ViewmodelMath.ease(ads);
        float es = ViewmodelMath.ease(sprint);
        Vector3f sway = ViewBob.sway(p.walkDist, ViewBob.amplitude(Minecraft.getInstance().options.bobView().get(),
                swayWalk, e, swayAction, LocalGun.stanceFactor()), es, SWAY_GAIT, TIP);
        SHOT_POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, RUN_PIVOT_VIEW, POCKET, e,
                es, pull, tiltDrawn, sway, QA, QR, rig.buttNode >= 0, XS);
        XS.mul(MUZZLE_FRAME).getTranslation(out);
        return WeaponPose.camera(yaw, pitch, roll, QS).transform(out);
    }

    /**
     * Offset rotations seen from the camera ({@link WeaponPose#offset}): {@code total} at view + {@code off},
     * {@code aim} at view + {@code off - lead}, {@code rec} = {@link WeaponPose#recoil}. Deg.
     */
    private static void offsets(float camYaw, float camPitch, float camRoll, float yaw, float pitch, float roll,
                                float[] off, float[] lead, Quaternionf total, Quaternionf aim, Quaternionf rec) {
        WeaponPose.offset(camYaw, camPitch, camRoll, yaw + off[0], pitch + off[1], roll, QS, total);
        WeaponPose.offset(camYaw, camPitch, camRoll, yaw + off[0] - lead[0], pitch + off[1] - lead[1], roll, QS, aim);
        WeaponPose.recoil(total, aim, rec);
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

    /** {@link #ladderLine} passes; residual turn {@link ViewProbe#ladderResidualDeg} after the last. */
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
     * mark error ({@link ViewProbe#ladderResidualDeg}).
     */
    private static void ladder(GunDef def, GunState s, GunRig rig, GunDef weapon, float range, Matrix4f frame) {
        muzzleFrame(def, s, reference, LADDER_MUZZLE);
        frame.invertAffine(LADDER_INV).mul(LADDER_MUZZLE, LADDER_MUZZLE);
        Vector3f o = LADDER_MUZZLE.getTranslation(LADDER_O).mul(rig.metres);
        Vec3 l = Zeroing.ladderLocal(new Vec3(o.x, o.y, -o.z), range,
                Zeroing.ladderFlight(weapon.ads().ladder(), weapon));
        Vector3f bore = LADDER_MUZZLE.transformDirection(LADDER_O.set(0, 0, -1)).normalize();
        LADDER_Q.rotationTo(bore, LADDER_L.set((float) l.x, (float) l.y, (float) -l.z));
        ViewProbe.PROBE.ladderResidualDeg = (float) Math.toDegrees(2 * Math.atan2(Math.sqrt(LADDER_Q.x * LADDER_Q.x
                + LADDER_Q.y * LADDER_Q.y + LADDER_Q.z * LADDER_Q.z), Math.abs(LADDER_Q.w)));
        frame.rotate(LADDER_Q.conjugate());
    }


    private static final Matrix4f LADDER_MUZZLE = new Matrix4f();
    private static final Matrix4f LADDER_INV = new Matrix4f();
    private static final Vector3f LADDER_O = new Vector3f();
    private static final Vector3f LADDER_L = new Vector3f();
    private static final Quaternionf LADDER_Q = new Quaternionf();

    /**
     * Sight on a rail: eye along the line of sight := the rail's {@code eye} plane, none => {@link #cheekPoint} (gun
     * stays at the face, the optic slides), as the iron cheek weld.
     */
    private static void railEye(GunDef def, GunState s, GunRig rig, Sights.Sight sight, Matrix4f frame) {
        GunDef.SlotDef sd = def.slots().get(sight.path().getFirst());
        GunDef.Rail r = sd == null || sd.rail() == null ? null : def.rails().get(sd.rail());
        if (r == null) {
            return;
        }
        Vector3f eye;
        if (r.eye() == null) {
            eye = cheekPoint(s, rig, RAIL_B);
        } else {
            SemanticInterface rail = rig.semantic.interfaceById(sd.rail());
            Vector3f start = reference[rail.require(RigRole.RAIL_START).nodeSlot()].getTranslation(RAIL_A);
            eye = reference[rail.require(RigRole.RAIL_END).nodeSlot()].getTranslation(RAIL_B).sub(start)
                    .mul(r.eye() / def.railLengthMm(sd.rail())).add(start);
        }
        Vector3f at = frame.getTranslation(RAIL_C);
        Vector3f forward = frame.transformDirection(RAIL_D.set(0, 0, -1)).normalize();
        frame.setTranslation(at.fma(eye.sub(at).dot(forward), forward));
    }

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

    private static final Matrix4f SWAP = new Matrix4f(), ARM_GUN = new Matrix4f(), ARM_DRAWN = new Matrix4f();
    /**
     * Left shoulder: {@link #X} without input motion x {@link ShoulderSwap#plane}
     * ({@link ShoulderSwap#pose(Matrix4f, Matrix4fc, float)}).
     */
    private static final WeaponPose REST_POSE = new WeaponPose();
    private static final Matrix4f REST_X = new Matrix4f(), MIRROR_PLANE = new Matrix4f(), SWAP_ARMS = new Matrix4f();
    private static final Vector3f NO_SWAY = new Vector3f();
    private static final Quaternionf NO_TURN = new Quaternionf();
    private static final Vector3f ARM_RIGHT_WRIST = new Vector3f();

    /**
     * {@link PlayerArms} from the shoulder ({@link ArmViewPose#stance}, pistol: square) to the hand goals on the drawn gun.
     * {@code mirror}: other arm ({@link ShoulderSwap#arm}), {@code renderMatrix} = {@link ShoulderSwap#mirrorX} of
     * {@code drawn}; held parts {@link GunRig#mirroredWristOnParts}; side bolt / handle work {@link #work}.
     */
    private static void solveArms(GunRig rig, Matrix4f renderMatrix, Matrix4f drawn, float ads, boolean mirror) {
        PlayerArms arms = PlayerArms.get();
        if (arms == null) return;
        ARM_VIEW.set(BASE_INVERSE).mul(renderMatrix).getUnnormalizedRotation(ARM_DRAWN_ROTATION).normalize();
        long now = System.nanoTime();
        float dt = armSolvedAt == 0 ? 0 : Math.min((now - armSolvedAt) * 1e-9F, 0.1F);
        armSolvedAt = now;
        if (mirror != armsSwapped) {
            armsSwapped = mirror;
            gripHeld[0] = gripHeld[1] = false;
            arms.swapSides();
            ArmViewPose.Bend.swapMirrored(ARM_BEND[0], ARM_BEND[1]);
        }
        for (int side = 0; side < 2; side++) {
            int arm = mirror ? 1 - side : side;
            Vector3f wrist = ARM_WRIST[arm], shoulder = ARM_SHOULDER[arm], poleOut = ARM_POLE[arm];
            rig.playerArmWristView(side, BASE_INVERSE, renderMatrix, wrist);
            if (pistolHold) ArmViewPose.shoulder(side == 1, shoulder);
            else ArmViewPose.stance(side == 1, ads, shoulder);
            ARM_ORIENTED[arm] = rig.playerArmOriented(side);
            if (ARM_ORIENTED[arm]) rig.playerArmRotation(side, ARM_DRAWN_ROTATION, ARM_HAND[arm]);
            ARM_HINTED[arm] = false;
            if (rig.playerArmPoleView(side, BASE_INVERSE, renderMatrix, poleOut) == null) {
                if (rig.playerArmHintView(side, BASE_INVERSE, renderMatrix, poleOut)) {
                    poleOut.sub(shoulder);
                    ARM_HINTED[arm] = true;
                } else {
                    poleOut.set(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE);
                }
            }
            if (mirror) {
                ARM_RIGHT_WRIST.set(wrist);
                ShoulderSwap.arm(wrist, shoulder, poleOut, ARM_ORIENTED[arm] ? ARM_HAND[arm] : null);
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
            Quaternionf hand = ARM_ORIENTED[arm] ? ARM_HAND[arm] : null;
            ARM_BEND[arm].limits(rig.def.pose().arms());
            float twist = ArmViewPose.solve(ARM_WRIST[arm], hand, ARM_SHOULDER[arm], ARM_POLE[arm], ARM_HINTED[arm],
                    arms.lengths, minReach, ArmViewPose.MAX_REACH, ARM_BEND[arm], dt, ARM_UPPER,
                    ARM_LOWER, ARM_ELBOW[arm]);
            arms.pose(arm, ARM_UPPER, ARM_LOWER, twist, ArmViewPose.swing(hand, ARM_LOWER), rig.def.pose().arms().twist());
        }
        NodePoints.captureArmBones(BASE, ARM_SHOULDER[0], ARM_ELBOW[0], ARM_WRIST[0], ARM_SHOULDER[1], ARM_ELBOW[1],
                ARM_WRIST[1]);
    }

    private static final Quaternionf[] ARM_HAND = {new Quaternionf(), new Quaternionf()};
    private static final boolean[] ARM_ORIENTED = new boolean[2], ARM_HINTED = new boolean[2];
    /** Per arm: its goal, rendered gun body frame, last frame without a hold; false => none yet. */
    private static final boolean[] gripHeld = new boolean[2], gripHeldOriented = new boolean[2],
            gripHeldHinted = new boolean[2];
    private static final Vector3f[] GRIP_HELD_WRIST = {new Vector3f(), new Vector3f()},
            GRIP_HELD_POLE = {new Vector3f(), new Vector3f()};
    private static final Quaternionf[] GRIP_HELD_HAND = {new Quaternionf(), new Quaternionf()};
    private static final Quaternionf WORK_FRAME_ROT = new Quaternionf(), WORK_HAND = new Quaternionf(),
            WORK_ROT = new Quaternionf();
    private static final Matrix4f WORK_FRAME = new Matrix4f(), DRAWN_FIX = new Matrix4f();
    private static final Vector3f WORK_WRIST = new Vector3f(), WORK_SHOULDER = new Vector3f(),
            WORK_POLE = new Vector3f();

    /**
     * Left shoulder, side bolt / charging handle work ({@link GunRig#rightWork} side 0, {@link GunRig#leftWork} side 1):
     * arm {@code side} -> the right-shoulder {@code side} hand goal, unmirrored on the drawn gun, by {@code w}; other
     * arm -> its last goal, carried by the gun body, by {@code hold}. Mirrored path: the other hand reaches across the
     * receiver.
     */
    private static void work(GunRig rig, Matrix4f drawn, float ads, int side, float w, float hold) {
        int other = 1 - side;
        WORK_FRAME.set(BASE_INVERSE).mul(drawn).mul(rig.palette[rig.weaponSlot]).getUnnormalizedRotation(WORK_FRAME_ROT)
                .normalize();
        if (hold <= 0) {
            WORK_FRAME.invertAffine(ARM_DRAWN).transformPosition(ARM_WRIST[other], GRIP_HELD_WRIST[other]);
            WORK_FRAME_ROT.transformInverse(ARM_POLE[other], GRIP_HELD_POLE[other]);
            WORK_FRAME_ROT.conjugate(GRIP_HELD_HAND[other]).mul(ARM_HAND[other]);
            gripHeldOriented[other] = ARM_ORIENTED[other];
            gripHeldHinted[other] = ARM_HINTED[other];
            gripHeld[other] = true;
            return;
        }
        if (gripHeld[other]) {
            WORK_FRAME.transformPosition(GRIP_HELD_WRIST[other], WORK_WRIST);
            WORK_FRAME_ROT.transform(GRIP_HELD_POLE[other], WORK_POLE);
            blendGoal(other, hold, WORK_WRIST, ARM_SHOULDER[other], WORK_POLE,
                    gripHeldOriented[other] ? WORK_HAND.set(WORK_FRAME_ROT).mul(GRIP_HELD_HAND[other]) : null,
                    gripHeldHinted[other]);
        }
        if (w <= 0) return;
        DRAWN_FIX.set(drawn).mul(rig.bodyFix());
        rig.playerArmWristView(side, BASE_INVERSE, DRAWN_FIX, WORK_WRIST);
        ARM_VIEW.set(BASE_INVERSE).mul(DRAWN_FIX).getUnnormalizedRotation(WORK_ROT).normalize();
        boolean oriented = rig.playerArmOriented(side);
        if (oriented) rig.playerArmRotation(side, WORK_ROT, WORK_HAND);
        if (pistolHold) ArmViewPose.shoulder(side == 1, WORK_SHOULDER);
        else ArmViewPose.stance(side == 1, ads, WORK_SHOULDER);
        boolean hinted = false;
        if (rig.playerArmPoleView(side, BASE_INVERSE, DRAWN_FIX, WORK_POLE) == null) {
            if (rig.playerArmHintView(side, BASE_INVERSE, DRAWN_FIX, WORK_POLE)) {
                WORK_POLE.sub(WORK_SHOULDER);
                hinted = true;
            } else {
                WORK_POLE.set(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE);
            }
        }
        blendGoal(side, w, WORK_WRIST, WORK_SHOULDER, WORK_POLE, oriented ? WORK_HAND : null, hinted);
    }

    /** {@code arm}'s goal -> the given one by {@code w}; orientation / hinted switch at w 0.5. */
    private static void blendGoal(int arm, float w, Vector3fc wrist, Vector3fc shoulder, Vector3fc pole,
                                  @Nullable Quaternionfc hand, boolean hinted) {
        ARM_WRIST[arm].lerp(wrist, w);
        ARM_SHOULDER[arm].lerp(shoulder, w);
        ARM_POLE[arm].lerp(pole, w);
        if (hand != null && ARM_ORIENTED[arm]) {
            ARM_HAND[arm].slerp(hand, w);
        } else if (w > 0.5F) {
            ARM_ORIENTED[arm] = hand != null;
            if (hand != null) ARM_HAND[arm].set(hand);
        }
        if (w > 0.5F) ARM_HINTED[arm] = hinted;
    }

    @Nullable
    private static PlayerModel<AbstractClientPlayer> playerModel(AbstractClientPlayer p) {
        return Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer r
                ? r.getModel() : null;
    }

    private static void arms(AbstractClientPlayer p, Matrix4f base, int light) {
        PlayerArms arms = PlayerArms.get();
        if (arms == null || playerModel(p) == null) return;
        arms.submit(base, light, ClipCheck.tint(ClipCheck.REST), p);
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

    /**
     * Hands: armed underbarrel's {@code grip_right} / {@code grip_left} by {@link LocalGun#underHold} (its motions
     * armed on the host animator: theirs instead); launcher (no {@code grip_left}): left on the host's magazine, right
     * through its load / unload ({@link LauncherHands}). Left, first present: brow (NVG), magnifier being flipped
     * ({@link MountRender.Aims#grab}), underbarrel action's {@code grab} / {@code pump_grab} (from its grip), PiP sight
     * being touched ({@link SightControl#touchPath}), its grip.
     */
    private static void touch(GunDef def, GunState s, GunRig rig, float now, float pt, Matrix4f m) {
        float hold = src.animator().underMotions() ? 0 : src.underHold(now);
        boolean launcher = hold > 0 && MountRender.launcherHold(s);
        boolean right = hold > 0 && underPoint(def, s, rig, RigRole.GRIP_RIGHT, TOUCH);
        GunAnimator ua = src.underAnimator();
        float reach = ua == null ? 0 : ua.reach(now, GunAnimator.FADE_S);
        if (launcher && right && reach > 0 && launcherPath(def, s, rig, ua.action(now), ua.stepFraction(now))) {
            TOUCH.lerp(PATH, reach);
        }
        rig.touch(0, TOUCH, right ? hold : 0);
        boolean held = hold > 0 && (launcher ? magHold(def, rig, HOLD)
                : underPoint(def, s, rig, RigRole.GRIP_LEFT, HOLD));
        float nvg = NvgClient.reach(pt);
        if (nvg > 0) {
            rig.touch(NVG_VIEW.set(BASE_INVERSE).mul(m).invertAffine()
                    .transformPosition(NvgHand.BROW, TOUCH), nvg);
            return;
        }
        float flip = SightControl.flipWeight(now);
        if (flip > 0) {
            rig.touch(AIMS.grab, AIMS.grabValid ? flip : 0);
            return;
        }
        if (!launcher && reach > 0 && !(src.animator().underMotions() && src.animator().clipped(now))
                && (ua.action(now) == GunAction.CYCLE
                ? MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.PUMP_GRAB, RigRole.GRAB)
                : MountRender.under(def, s, rig.palette, UNDER_NODE, RigRole.GRAB))) {
            UNDER_NODE.getTranslation(TOUCH);
            rig.touch(held ? HOLD.lerp(TOUCH, reach) : TOUCH, held ? hold + (1 - hold) * reach : reach);
            return;
        }
        float w = SightControl.touchWeight(now);
        List<Slot> path = SightControl.touchPath();
        int k = -1;
        if (w > 0 && path != null) {
            List<Sights.Sight> list = SightControl.list(def, s);
            int skip = list.getFirst().path() == null ? 1 : 0;
            for (int i = 0; i < list.size(); i++) {
                if (path.equals(list.get(i).path())) {
                    k = i - skip;
                    break;
                }
            }
        }
        if (k >= 0 && k < AIMS.count) {
            rig.touch(AIMS.frames[k].getTranslation(TOUCH), w);
            return;
        }
        rig.touch(HOLD, held ? hold : 0);
    }

    /** Armed underbarrel's {@code role} node, posed, gun model space -> {@code out}; false => none. */
    private static boolean underPoint(GunDef def, GunState s, GunRig rig, RigRole role, Vector3f out) {
        List<Slot> path = Underbarrel.selected(s);
        if (path == null || !Tree.mount(s.attachments(), path).def().semanticRig().has(role)
                || !MountRender.under(def, s, rig.palette, UNDER_NODE, role)) {
            return false;
        }
        UNDER_NODE.getTranslation(out);
        return true;
    }

    private static final Vector3f HOLD = new Vector3f();
    private static final Vector3f PATH = new Vector3f();
    private static final Vector3f[] PATH_POINTS = new Vector3f[LauncherHands.Point.values().length];
    /** Vest pocket below GRIP_RIGHT, gun model metres (+Y up, +Z back). */
    private static final Vector3fc POUCH = new Vector3f(0.06F, -0.28F, 0.08F);

    static {
        Arrays.setAll(PATH_POINTS, i -> new Vector3f());
    }

    /** Host magazine hold point, gun model space -> {@code out}; false => host has no MAG_SOCKET. */
    private static boolean magHold(GunDef def, GunRig rig, Vector3f out) {
        int slot = rig.roleSlot(RigRole.MAG_SOCKET);
        if (slot < 0) return false;
        MountRender.magHold(rig.palette[slot], def.metresPerUnit(), out);
        return true;
    }

    /** Launcher right hand goal for {@code action} -> {@link #PATH}; {@link #TOUCH} = its trigger. False => none. */
    private static boolean launcherPath(GunDef def, GunState s, GunRig rig, GunAction action, float fraction) {
        int grip = rig.roleSlot(RigRole.GRIP_RIGHT);
        if (grip < 0) return false;
        PATH_POINTS[LauncherHands.Point.TRIGGER.ordinal()].set(TOUCH);
        rig.palette[grip].getTranslation(PATH_POINTS[LauncherHands.Point.POUCH.ordinal()])
                .fma(1 / def.metresPerUnit(), POUCH);
        boolean slide = underPoint(def, s, rig, RigRole.GRAB, PATH_POINTS[LauncherHands.Point.GRAB.ordinal()])
                && underPoint(def, s, rig, RigRole.EJECT, PATH_POINTS[LauncherHands.Point.BREECH.ordinal()]);
        if (!underPoint(def, s, rig, RigRole.MUZZLE, PATH_POINTS[LauncherHands.Point.MUZZLE.ordinal()])) return false;
        return LauncherHands.at(action, slide, fraction, PATH_POINTS, PATH);
    }
}
