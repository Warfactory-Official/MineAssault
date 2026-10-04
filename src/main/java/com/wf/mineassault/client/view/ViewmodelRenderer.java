package com.wf.mineassault.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.wf.wflib.client.cam.FeedPass;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.norwood.ahf.stance.AhfStance;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.client.SightControl;
import com.wf.mineassault.client.fx.MuzzleFx;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.ServerRules;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MassProperties;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.gun.Weights;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.Item;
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
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector2f;
import org.joml.Vector4f;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * First-person gun: {@link RenderHandEvent} main hand cancelled, gun submitted to GemRender's HAND pass (flushed at
 * the tail of {@code renderHandsWithItems}), uniformly half-scale arms rendered backward from the grip. One metric weapon pose
 * ({@link WeaponPose}) per frame, hand projection = world FOV with its own planes ({@link WeaponPose#handProjection},
 * world bob kept); shots leave its muzzle ({@link #shotOrigin}).
 */
public final class ViewmodelRenderer {
    /**
     * Wall: pull back along the gun axis up to {@link #PULL_MAX} m, then tilt down over {@link #TILT_SPAN} m more; drawn
     * tilt capped on screen ({@link WeaponPose#tiltCap}).
     */
    static final float PULL_MAX = 0.3F, TILT_SPAN = 0.3F, TILT_MAX_DEG = 60, WALL_MARGIN = 0.04F, WALL_TAU_S = 0.05F;

    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    /** Harness toggle: false => bipod layer off (legs drawn = on/off pixel diff). */
    static boolean bipodLayer = true;
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f VM = new Matrix4f();
    private static final Vector3f TIP = new Vector3f();
    private static final Vector4f P = new Vector4f();
    private static final PoseStack ARM = new PoseStack();
    private static final Matrix4f ARM_POSE = new Matrix4f();
    private static final Matrix4f BASE_INVERSE = new Matrix4f();
    private static final Quaternionf ARM_ROTATION = new Quaternionf();
    private static final Vector3f ARM_DIRECTION = new Vector3f();
    private static final Vector3f ARM_WRIST = new Vector3f();
    private static final Vector3f ARM_RIGHT_PALM = new Vector3f();
    private static final Vector3f ARM_RIGHT_ELBOW = new Vector3f();
    private static final Vector3f ARM_LEFT_ELBOW = new Vector3f();
    private static final Vector3f ARM_POLE_SCRATCH = new Vector3f();
    static final Vector3f ARM_BODY_RIGHT = new Vector3f();
    static final Vector3f ARM_BODY_LEFT = new Vector3f();
    private static final Vector3f ARM_DEBUG_BODY_RIGHT = new Vector3f();
    private static final Vector3f ARM_DEBUG_BODY_LEFT = new Vector3f();
    private static final Vector3f ARM_END = new Vector3f();
    private static final Vector3f ARM_END_DIRECTION = new Vector3f();
    private static final Vector4f ARM_CLIP = new Vector4f();
    private static final Matrix4f ARM_CROP_VIEW = new Matrix4f();
    private static final float[] OFFSET = new float[2];
    private static final int[] HIDE = new int[32];
    private static final Matrix4f MAG_POSE = new Matrix4f();
    private static final Matrix4f MAG_MOUNT_INV = new Matrix4f();
    private static final Matrix4f HANDLING_MAG_POSE = new Matrix4f();
    private static final Matrix4f HANDLING_IDENTITY = new Matrix4f();
    private static final Matrix4f TURN_TRANSFORM = new Matrix4f();
    private static final Matrix4f DRAW = new Matrix4f();
    private static final HandlingInertia HANDLING = new HandlingInertia();
    private static final TurnInertia TURN_INERTIA = new TurnInertia();
    private static final ArmCropSmoother ARM_CROP_SMOOTHER = new ArmCropSmoother();
    private static volatile float serverTurnInertiaMultiplier = 1.0F;
    private static final Vector2f TURN_LAG = new Vector2f();
    private static final Quaternionf TURN_QUAT = new Quaternionf();
    private static final Vector3f HANDLING_PIVOT_MODEL = new Vector3f();
    private static final Vector3f HANDLING_PIVOT_METERS = new Vector3f();
    private static final Vector3f HANDLING_PIVOT_VIEW = new Vector3f();
    private static final ArmSkin ARM_SKIN = new ArmSkin();
    private static final float[] SHAKE_DEG = new float[3];
    /** View-space camera shake of the last drawn hand frame ({@code parts.camera}); frame counter it was set in. */
    private static final Quaternionf SHAKE = new Quaternionf();
    private static final Quaternionf Q = new Quaternionf();
    private static final Quaternionf R = new Quaternionf();
    private static final Quaternionf IDENTITY = new Quaternionf();
    private static final Vector3f EULER = new Vector3f();
    private static long frame;
    private static long shakeFrame = -2;
    // Placement hides of the fitted tree; recomputed when the tree or rig changes.
    @Nullable
    private static Map<Slot, Mount> fitted;
    @Nullable
    private static GunRig fittedRig;
    private static int hideCount;
    private static final MountRender.Aims AIMS = new MountRender.Aims();
    /** {@link #AIMS} on {@link GunRig#reference}: alignment (animations move the gun off it). */
    private static final MountRender.Aims REF_AIMS = new MountRender.Aims();
    private static final SightAlign ALIGN = new SightAlign();
    /** This frame's {@link GunRig#reference} / {@link GunRig#referenceEmpty}, by the animator's base. */
    private static Matrix4f[] reference;
    private static final Vector3f OFF = new Vector3f();
    private static final Vector3f ROT = new Vector3f();
    private static final Vector3f[] POINT = {new Vector3f(), new Vector3f()};
    private static final Matrix4f[] FRAME = {new Matrix4f(), new Matrix4f()};
    private static final int NONE = 0, POINT_ONLY = 1, ORIENTED = 2;
    private static final int[] AIM = new int[2];
    private static final float[] CANT = new float[2];
    private static float swayAction = 1;
    private static float swayAt;

    // Weapon pose inputs ({@link #prepare}): full-ADS placement, its butt, pocket; def + frame prepared for.
    private static final Matrix4f ALIGNED = new Matrix4f();
    private static final Matrix4f P_ADS = new Matrix4f();
    private static final Vector3f BUTT_ADS = new Vector3f();
    private static final Vector3f HIP_GRIP_ADS = new Vector3f();
    private static final Vector3f HAND_CANDIDATE_ADS = new Vector3f();
    private static final Vector3f MUZZLE_ADS = new Vector3f();
    private static final Matrix4f MUZZLE_FRAME = new Matrix4f();
    // TODO(stage 11): keep these legacy contact-name fallbacks only until old packs author GRIP_RIGHT frames.
    private static final String[] HIP_GRIP_NODES = {"grip_r", "socket_righthand_pos", "gun_hand2"};
    private static boolean pistolHold;
    private static String hipGripSource = "rear fallback";
    private static final Vector3f POCKET = new Vector3f();
    private static final Vector3f HIP_OFFSET = new Vector3f();
    /** ADS push of the prepared gun, m ({@link WeaponPose#push}, sight switch blended); active sight's clearance. */
    private static float push;
    private static float clearActive = Float.POSITIVE_INFINITY;
    /** Full-ADS hand near plane of the prepared gun, m (pushed; 0 none). */
    private static float adsCut;
    /** {@link #CLEAR} rows by {@code (rig, reference, attachments, sight, harness FOV)}. */
    private static final Map<List<Object>, float[]> CLEARANCE = new HashMap<>();
    private static final SightClearance SIGHT_CLEARANCE = new SightClearance();
    private static final Matrix4f RAW = new Matrix4f();
    /**
     * {@link SightClearance} row of the active sight {@code {clearance m (-1 none), tube tris, tris, cut before, cut
     * after, push m, ADS cut m (unpushed, 0 none), behind m (-1 none)}}; cuts + push only while {@link BarrelProbe#on}
     * (harness).
     */
    public static final float[] CLEAR = new float[8];
    /** Pack near plane: 0.05 aligned units (MW's own), floored at 0.05 / 8 m (pre-row-20 eye scale cap). */
    private static final float PRE_NEAR = 0.05F, PRE_SCALE = 8;
    private static final int[] NO_HIDE = new int[0];
    public static int clearRuns;
    private static final Matrix4f HAND_PROJ = new Matrix4f();
    /** Harness: this frame's hand near plane, m. */
    public static float handNear = WeaponPose.HAND_NEAR;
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
    private static final float[] SHOT_LEAD = new float[2];
    private static final Quaternionf QS = new Quaternionf();
    private static final Quaternionf QZ = new Quaternionf();
    private static final Vector3f SWAY = new Vector3f();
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

    /** This frame's view-space muzzle socket (drawn pose, metres, unscaled); valid while {@link #muzzleValid}. */
    public static final Matrix4f MUZZLE = new Matrix4f();
    public static boolean muzzleValid;
    /** Harness: CPU of the drawn-gun hand pass (pose, submits, arms, FX), summed; frames; row 15 parts of it; row 14 wall + pose + arm IK + near scale + crosshair. */
    public static long handNanos;
    public static long poseNanos;
    public static long partsNanos;
    public static int handFrames;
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
    /** Harness ({@link BarrelProbe#on}): muzzle as rasterized (submitted matrix), window px. */
    public static final float[] MUZZLE_DRAWN_PX = new float[2];
    public static final float BEHIND = -1e6F;
    /** Harness ({@link BarrelProbe#on}): right / left vanilla arm cube length, view m (unscaled pose). */
    /** Vanilla arm cube length, pose units (12 px). */
    private static final float ARM_CUBE = 0.75F;

    private ViewmodelRenderer() {
    }

    /**
     * Hand event is skipped in third person, F1, sleeping => muzzle cleared per frame, set only by a drawn hand; wall
     * state dropped after a frame without one.
     */
    public static void onFrame(RenderFrameEvent.Pre e) {
        NodePoints.begin();
        muzzleValid = false;
        CROSS[2] = 0;
        if (wallFrame != frame) {
            pull = tilt = tiltDrawn = 0;
        }
        frame++;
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
        m.getNormalizedRotation(R);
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
        if (shake(SHAKE_DEG)) {
            e.setYaw(e.getYaw() - SHAKE_DEG[0]);
            e.setPitch(e.getPitch() - SHAKE_DEG[1]);
            e.setRoll(e.getRoll() - SHAKE_DEG[2]);
        }
    }

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        GunItem held = LocalGun.held();
        ItemStack holstered = LocalGun.holstered();
        if (p == null || held == null || holstered == null && !(p.getMainHandItem().getItem() instanceof GunItem)) {
            return;
        }
        e.setCanceled(true);
        ItemStack stack = holstered != null ? holstered : p.getMainHandItem();
        // Hotbar change between ticks: held (tick) != stack (frame) => skip until LocalGun re-equips.
        if (e.getHand() == InteractionHand.OFF_HAND || stack.getItem() != held) {
            return;
        }
        GunDef def = held.def();
        GunRig rig = GunModels.rig(def);
        GunAnimator anim = LocalGun.animator();
        if (rig == null || anim == null) {
            return;
        }
        long t0 = System.nanoTime();
        float pt = e.getPartialTick();
        float now = LocalGun.now(pt);
        float ads = ViewmodelMath.ease(LocalGun.ads(pt));
        float sprint = ViewmodelMath.ease(LocalGun.sprint(pt));
        GunState s = LocalGun.state(stack);

        anim.stride(LocalGun.stride(pt));
        anim.sample(now, ads, SAMPLE);
        anim.layers(bipodLayer ? ViewmodelMath.ease(LocalGun.bipod(pt)) : 0, LocalGun.selector(pt), sprint,
                LocalGun.triggerHeld(), now, SAMPLE);
        if (s.attachments() != fitted || rig != fittedRig) {
            fitted = s.attachments();
            fittedRig = rig;
            hideCount = placementHides(rig, def, s);
        }
        long p0 = System.nanoTime();
        MagRef mag = s.mag().orElse(null);
        MagDraw md = MagDraw.of(def, mag == null ? null : mag.def(), mag == null ? 0 : mag.contents().total(),
                mag == null ? 0 : mag.half(), LocalGun.incoming(), SAMPLE.action != null
                && GunAnimator.reloading(SAMPLE.action), SAMPLE.time, rig.swapAt(SAMPLE.clip));
        boolean showMag = GunAnimator.showsMag(md != null, SAMPLE.action);
        MagRig magRig = md != null && showMag && md.modelled() ? GunModels.magRig(rig, md.def()) : null;
        boolean semanticMag = magRig != null && SemanticMount.canSeat(rig.semantic, magRig.semantic);
        int rounds = mag != null ? mag.live() : GunLogic.internalFeed(def) ? s.internal().total() : 0;
        int capacity = mag != null ? mag.def().capacity()
                : def.feed() instanceof GunDef.Feed.Internal in ? in.capacity() : 0;
        long parts = System.nanoTime() - p0;
        // MW: a drawn magazine model's rounds replace the gun's bulletModel_ nodes.
        rig.pose(SAMPLE, showMag, HIDE, hideCount, md == null ? null : rig.magNodes.get(md.def().id()),
                magRig == null ? rounds : 0, capacity - rounds, magRig == null ? null : MAG_POSE);
        if (semanticMag) {
            SemanticMount.seat(rig.palette[rig.roleSlot(RigRole.MAG_SOCKET)],
                    magRig.mountFrame(), MAG_POSE, MAG_MOUNT_INV);
        }
        MountRender.draw(def, s, rig.table, rig.palette, null, 0, 0, DirectPass.HAND, AIMS);
        prepare(def, s, rig, anim, now);

        Matrix4f m = VIEW.set(e.getPoseStack().last().pose());
        counterVanilla(p, pt, m);
        BASE.set(m);
        boolean bobView = mc.options.bobView().get();
        float walk = p.walkDist + (p.walkDist - p.walkDistO) * pt;
        float bob = Mth.lerp(pt, p.oBob, p.bob);
        swayAction = ViewBob.approach(swayAction, ViewBob.actionTarget(SAMPLE.action),
                Mth.clamp(now - swayAt, 0, 0.25F));
        ViewBob.sway(walk, ViewBob.amplitude(bobView, bob, ads, swayAction, LocalGun.stanceFactor()), sprint, SWAY);
        LocalGun.offset(mc, pt, OFFSET);
        Camera cam = mc.gameRenderer.getMainCamera();
        LocalGun.lead(LEAD);
        offsets(cam.getYRot(), cam.getXRot(), cam.getRoll(), p.getViewYRot(pt), p.getViewXRot(pt),
                AhfStance.cameraRoll(p, pt), OFFSET, LEAD, QOFF, QAIM, QREC);
        long w0 = System.nanoTime();
        wall(p, cam, def, s, rig, ads, sprint, w0);
        swayAt = now;
        POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, POCKET, ads, sprint, pull, tiltDrawn,
                SWAY, QAIM, QREC, rig.buttNode >= 0, X);
        var win = mc.getWindow();
        handNear = WeaponPose.handNear(adsCut, pull, ads);
        WeaponPose.handProjection(handFov, (float) win.getWidth() / win.getHeight(), handNear, HAND_PROJ);
        m.set(BASE).mul(X);
        applyTurnInertia(m, def, s, rig, md, magRig, semanticMag);
        positionWeaponForArmCrop(rig, SAMPLE, m, BASE, handFov,
                (float) win.getWidth() / win.getHeight(), HAND_PROJ);
        if (mc.level != null) {
            ViewmodelTrace.frame(def, s, rig, SAMPLE, stack, mc.level, ads, sprint, pull, tiltDrawn, worldFov,
                    cam.getYRot(), cam.getXRot(), cam.getRoll(), win.getWidth(), win.getHeight(), P_ADS, X, BASE, m,
                    POCKET, HIP_GRIP_ADS, hipGripSource,
                    pistolHold, push, CLEAR);
        }
        RenderSystem.setProjectionMatrix(HAND_PROJ, VertexSorting.DISTANCE_TO_ORIGIN);
        NodePoints.pose(pistolHold, hipGripSource, POCKET, POSE.pivot, POSE.butt, BASE);
        NodePoints.capture("gun", rig.table, rig.palette, m);
        if (rig.semantic != null) NodePoints.captureSemantic("gun", rig.semantic, rig.palette, m);
        NodePoints.captureHandTargets(rig.table, rig.palette, m);
        long pose = System.nanoTime() - w0;

        int light = e.getPackedLight();
        DirectRenderer.submit(rig.model, rig.palette, rig.morphs, m, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null, ARM_SKIN);
        p0 = System.nanoTime();
        if (magRig != null) {
            magRig.pose(md.rounds());
            DRAW.set(m).mul(MAG_POSE);
            if (!semanticMag && md.render() != null && !md.render().transforms().isEmpty()) {
                MountRender.mw(DRAW, md.render().transforms().get(md.half()));
            }
            DirectRenderer.submit(magRig.model, magRig.palette, magRig.morphs, DRAW, light, OverlayTexture.NO_OVERLAY,
                    0xFFFFFFFF, DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
            NodePoints.capture("mag", magRig.model.layout().nodeTable(), magRig.palette, DRAW);
        }
        camera(rig, m);
        partsNanos += parts + System.nanoTime() - p0;
        MountRender.draw(def, s, rig.table, rig.palette, m, light, OverlayTexture.NO_OVERLAY, DirectPass.HAND, null);
        PipScope.hand(def, s, rig, m, handFov, now, AIMS);
        Reticle.hand(def, s, rig, m, AIMS, REF_AIMS, ads, handFov, now);
        if (muzzleFrame(def, s, rig, rig.palette, MUZZLE_FRAME)) {
            MUZZLE.set(X).mul(MUZZLE_FRAME);
            muzzleValid = true;
            if (BarrelProbe.on) {
                project(P.set(DRAW.set(m).mul(MUZZLE_FRAME).getTranslation(TIP), 1), MUZZLE_DRAWN_PX);
            }
        }
        arms(p, rig, BASE, m, e.getMultiBufferSource(), light);
        Vec3 muzzle = null;
        Vec3 eject = null;
        BUTT_VIEW.set(POSE.butt);
        screen(BUTT_VIEW, BUTT_PX);
        barrel(X, V);
        if (muzzleValid) {
            muzzle = toWorld(cam, MUZZLE.getTranslation(MUZZLE_VIEW));
            screen(MUZZLE_VIEW, MUZZLE_PX);
            if (rig.eject >= 0) {
                eject = toWorld(cam, DRAW.set(X).mul(rig.palette[rig.eject]).getTranslation(TIP));
            }
        }
        Vector3f dir = cam.rotation().transform(W.set(V));
        Vector3f left = cam.getLeftVector();
        MuzzleFx.drawn(p, def, s, muzzle, eject, new Vec3(dir.x, dir.y, dir.z), new Vec3(-left.x, -left.y, -left.z),
                pt);
        long c0 = System.nanoTime();
        crosshair(p, def, s, pt, cam, sprint, ads);
        poseNanos += pose + System.nanoTime() - c0;
        if (muzzle != null && BarrelProbe.on) {
            Vector3f d = cam.rotation().transform(W.set(V));
            BarrelProbe.drawn(muzzle, new Vec3(d.x, d.y, d.z));
        }
        handNanos += System.nanoTime() - t0;
        handFrames++;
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
     * gun axis, beyond {@link #PULL_MAX} tilt down; eased ({@link #WALL_TAU_S}). No muzzle => none.
     */
    private static void wall(LocalPlayer p, Camera cam, GunDef def, GunState state, GunRig rig, float ads, float sprint,
                             long nanos) {
        wallFrame = frame;
        float need = 0;
        if (muzzleFrame(def, state, rig, reference, MUZZLE_FRAME)) {
            POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, POCKET, ads, sprint, 0, 0,
                    SWAY, QAIM, QREC, rig.buttNode >= 0, XS);
            // TODO: ClipContext + Vec3 + BlockHitResult allocated per frame; Level.clip takes no reusable context.
            Vec3 from = toWorld(cam, POSE.butt);
            Vec3 to = toWorld(cam, XS.mul(MUZZLE_FRAME, DRAW).getTranslation(TIP));
            BlockHitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, p));
            if (hit.getType() != HitResult.Type.MISS) {
                need = (float) to.distanceTo(hit.getLocation()) + WALL_MARGIN;
            }
        }
        float pullTo = Math.min(need, PULL_MAX);
        float tiltTo = need > PULL_MAX ? TILT_MAX_DEG * Math.min((need - PULL_MAX) / TILT_SPAN, 1) : 0;
        float k = (float) Math.exp(-Mth.clamp((nanos - wallNanos) / 1e9F, 0, 0.25F) / WALL_TAU_S);
        wallNanos = nanos;
        pull = pullTo + (pull - pullTo) * k;
        tilt = tiltTo + (tilt - tiltTo) * k;
        tiltDrawn = 0;
        if (tilt > 1e-3F && muzzleFrame(def, state, rig, reference, MUZZLE_FRAME)) {
            POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, POCKET, ads, sprint, PULL_MAX, 0,
                    SWAY, QAIM, QREC, rig.buttNode >= 0, XS);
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
        MountRender.draw(def, s, rig.table, reference, null, 0, 0, DirectPass.HAND, REF_AIMS);
        align(def, s, rig, now, ALIGNED);
        if (!rig.buttSet) {
            rig.deriveButt(ALIGNED);
        }
        WeaponPose.ads(ALIGNED, rig.metres, rig.butt, P_ADS, BUTT_ADS);
        GunDef.Pose pose = PoseOverrides.effective(def);
        List<Sights.Sight> list = SightControl.list(def, s);
        int active = Math.min(Math.max(SightControl.active(), 0), list.size() - 1), prev = SightControl.previous();
        push = push(def, s, rig, list, active, pose);
        System.arraycopy(lastClear, 0, CLEAR, 0, CLEAR.length);
        clearActive = CLEAR[0];
        CLEAR[0] = Float.isFinite(CLEAR[0]) ? CLEAR[0] : -1;
        CLEAR[7] = Float.isFinite(CLEAR[7]) ? CLEAR[7] : -1;
        adsCut = CLEAR[6] > 0 ? CLEAR[6] + push : 0;
        if (prev >= 0 && prev < list.size() && prev != active) {
            float w = SightControl.blend(now);
            push = w * push + (1 - w) * push(def, s, rig, list, prev, pose);
        }
        WeaponPose.pushAds(P_ADS, BUTT_ADS, push);
        WeaponPose.clampOffset(pose.hipOffset(), HIP_OFFSET);
        pistolHold = WeaponPose.pistol(rig.length, rig.buttNode >= 0, pose.hold());
        POCKET.set(WeaponPose.pocket(rig.length, rig.buttNode >= 0, pose.hold())).add(HIP_OFFSET);
        HIP_GRIP_ADS.set(BUTT_ADS);
        hipGripSource = "rear fallback";
        if (pistolHold) {
            if (muzzleFrame(def, s, rig, reference, MUZZLE_FRAME)) {
                MUZZLE_FRAME.getTranslation(TIP);
                P_ADS.transformPosition(TIP, MUZZLE_ADS);
            }
            String authoredHipGripNode = pose.hipGripNode();
            int authoredHipGripSlot = authoredHipGripNode == null ? -1 : rig.slot(authoredHipGripNode);
            if (authoredHipGripSlot >= 0) {
                reference[authoredHipGripSlot].getTranslation(TIP);
                P_ADS.transformPosition(TIP, HIP_GRIP_ADS);
                hipGripSource = authoredHipGripNode;
            } else if (rig.semantic != null) {
                int slot = rig.roleSlot(RigRole.GRIP_RIGHT);
                reference[slot].getTranslation(TIP);
                P_ADS.transformPosition(TIP, HIP_GRIP_ADS);
                hipGripSource = rig.semantic.require(RigRole.GRIP_RIGHT).gltfNodeName();
            } else {
                String[] contacts = HIP_GRIP_NODES;
                for (String name : contacts) {
                    int slot = rig.slot(name);
                    if (slot >= 0) {
                        reference[slot].getTranslation(TIP);
                        P_ADS.transformPosition(TIP, HAND_CANDIDATE_ADS);
                        if (!muzzleFrame(def, s, rig, reference, MUZZLE_FRAME)
                                || WeaponPose.plausibleGrip(HAND_CANDIDATE_ADS, MUZZLE_ADS, rig.length)) {
                            HIP_GRIP_ADS.set(HAND_CANDIDATE_ADS);
                            hipGripSource = name;
                            break;
                        }
                    }
                }
            }
        }
    }

    /** {@link WeaponPose#push} of sight {@code i} ({@link #alignedRaw}; clearance cached). */
    private static float push(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i, GunDef.Pose pose) {
        alignedRaw(def, s, rig, list, i, RAW);
        List<Object> key = List.of(rig, reference, s.attachments(), i, BarrelProbe.on ? Math.round(worldFov) : 0);
        float[] row = CLEARANCE.get(key);
        float muzzle = muzzleFrame(def, s, rig, reference, MUZZLE_FRAME)
                ? -RAW.mul(MUZZLE_FRAME, DRAW).m32() : 0;
        if (row == null) {
            if (CLEARANCE.size() > 64) {
                CLEARANCE.clear();
            }
            row = clearance(def, s, rig, RAW, pose.eyeRelief(), muzzle, refined(def, s, list.get(i)));
            CLEARANCE.put(key, row);
        }
        lastClear = row;
        return def.anchors() != null ? 0
                : WeaponPose.push(row[0], row[7], pose.eyeRelief(), muzzle, refined(def, s, list.get(i)));
    }

    private static boolean muzzleFrame(GunDef def, GunState state, GunRig rig, Matrix4f[] palette, Matrix4f out) {
        return MountRender.muzzle(def, state, rig.table, palette, out);
    }

    /** Adds a view-only angular lag around the current contact pivot; camera aim and projectile direction stay put. */
    private static void applyTurnInertia(Matrix4f modelToView, GunDef def, GunState state, GunRig rig, MagDraw mag,
                                         MagRig magazineRig, boolean semanticMagazine) {
        long now = System.nanoTime();
        if (!rig.handlingPivot(pistolHold, HANDLING_PIVOT_MODEL)) {
            TURN_INERTIA.sample(0, 0, true, now, TURN_LAG);
            return;
        }
        HANDLING_PIVOT_METERS.set(HANDLING_PIVOT_MODEL).mul(def.metresPerUnit());
        HANDLING.clear();
        MassProperties gunMass = ModelMassProperties.resolve(rig.model, def.massKg(), def.massProperties(),
                def.metresPerUnit(), true);
        HANDLING.add(gunMass, HANDLING_IDENTITY.identity(), def.metresPerUnit(), def.metresPerUnit(),
                HANDLING_PIVOT_METERS);
        MountRender.visit(def, state, rig.table, rig.reference, (attachment, slot, model, rest, frame) -> {
            MassProperties properties = ModelMassProperties.resolve(model, attachment.massKg(),
                    attachment.massProperties(), attachment.metresPerUnit(), false);
            HANDLING.add(properties, frame, attachment.metresPerUnit(), def.metresPerUnit(),
                    HANDLING_PIVOT_METERS);
        });
        // TODO: Add TACZ magazine inertia after its model-less magazine defs gain per-gun mount/COM data.
        if (mag != null && magazineRig != null) {
            HANDLING_MAG_POSE.set(MAG_POSE);
            if (!semanticMagazine && mag.render() != null && !mag.render().transforms().isEmpty()) {
                MountRender.mw(HANDLING_MAG_POSE, mag.render().transforms().get(mag.half()));
            }
            float magazineMassKg = mag.def().massKg();
            MagRef seated = state.mag().orElse(null);
            if (seated != null && seated.def() == mag.def()) {
                magazineMassKg = (float) Weights.magazine(mag.def(), seated.contents());
            }
            MassProperties magazineProperties = ModelMassProperties.resolve(magazineRig.model, mag.def().massKg(),
                    mag.def().massProperties(), mag.def().metresPerUnit(), false);
            magazineProperties = withMass(magazineProperties, magazineMassKg);
            HANDLING.add(magazineProperties, HANDLING_MAG_POSE, mag.def().metresPerUnit(),
                    def.metresPerUnit(), HANDLING_PIVOT_METERS);
        }
        HANDLING.scale(serverTurnInertiaMultiplier);
        TURN_INERTIA.sample(HANDLING.pitchKgM2(), HANDLING.yawKgM2(), LocalGun.triggerHeld(), now, TURN_LAG);
        if (TURN_LAG.lengthSquared() < 1e-6F) return;
        modelToView.transformPosition(HANDLING_PIVOT_MODEL, HANDLING_PIVOT_VIEW);
        TURN_QUAT.rotationXYZ(ViewmodelMath.rad(TURN_LAG.y), ViewmodelMath.rad(TURN_LAG.x), 0);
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

    public static void resetTurnInertia() {
        TURN_INERTIA.reset();
        ARM_CROP_SMOOTHER.reset();
    }

    public static void onServerRules(ServerRules rules) {
        serverTurnInertiaMultiplier = Math.clamp(rules.turnInertiaMultiplier(), 0, 5);
    }

    /**
     * Declared aim (gun {@code ads.aimNode}, sight / placement {@code aimNode}): converter aim points refined at the pack
     * eye distance => default push FORBIDDEN (`ma_sights`: pushed nakara ballista / mor12 irons 16 / 18 px off, 0.35
     * unpushed).
     */
    private static boolean refined(GunDef def, GunState s, Sights.Sight sight) {
        if (def.anchors() != null) {
            return true;
        }
        if (sight.path() == null) {
            return def.ads().aimNode() != null;
        }
        GunDef.Placement pl = topPlacement(def, s, sight);
        return pl != null && pl.aimNode() != null
                || com.wf.mineassault.attach.Tree.mount(s.attachments(), sight.path()).def()
                        .sight(sight.channel()).aimNode() != null;
    }

    private static float[] lastClear = new float[CLEAR.length];

    /** Drawn ADS eye relief of the active sight, m (+inf: nothing on the line of sight). */
    public static float relief() {
        return clearActive + push;
    }

    public static float push() {
        return push;
    }

    /** Resource reload: models replaced. */
    public static void onReload() {
        CLEARANCE.clear();
    }

    /**
     * {@link #CLEAR} row of the gun + mounts under {@code eye} (full ADS, unpushed): centre-ray blocker inside the
     * pack near plane ({@code 0.05} pack units, >= 6.25 mm: MW eyes inside rear housings) => cut through it; tube
     * clearance beyond that cut. Harness ({@link BarrelProbe#on}): visible cuts before (pack near, unpushed) / after.
     */
    private static float[] clearance(GunDef def, GunState s, GunRig rig, Matrix4fc eye, @Nullable Float relief,
                                     float muzzle, boolean refined) {
        SightClearance c = SIGHT_CLEARANCE;
        float[] row = new float[CLEAR.length];
        float k = (float) Math.cbrt(Math.abs(eye.determinant3x3()) / Math.abs(ALIGNED.determinant3x3()));
        float packNear = Math.max(PRE_NEAR * k, PRE_NEAR / PRE_SCALE);
        c.begin();
        int[] hidden = Arrays.copyOf(rig.hidden, rig.hidden.length + hideCount);
        System.arraycopy(HIDE, 0, hidden, rig.hidden.length, hideCount);
        c.add(rig.model, reference, eye, hidden, hidden.length);
        MountRender.visit(def, s, rig.table, reference, (attachment, slot, model, rest, frame) ->
                c.add(model, rest, DRAW.set(eye).mul(frame), NO_HIDE, 0));
        float block = c.block(packNear);
        float cut = block > 0 ? block + WeaponPose.BLOCK_MARGIN : 0;
        row[0] = c.clearance(cut);
        row[1] = c.tube;
        row[2] = c.triangles();
        row[6] = cut;
        row[7] = c.behind();
        if (BarrelProbe.on) {
            var win = Minecraft.getInstance().getWindow();
            float tanY = (float) Math.tan(ViewmodelMath.rad(worldFov) / 2), tanX = tanY * win.getWidth() / win.getHeight();
            float p = WeaponPose.push(row[0], row[7], relief, muzzle, refined);
            row[3] = c.cuts(0, packNear, tanX, tanY);
            row[4] = c.cuts(p, Math.max(WeaponPose.HAND_NEAR, cut > 0 ? cut + p : 0), tanX, tanY);
            row[5] = p;
        }
        clearRuns++;
        return row;
    }

    /**
     * Shot origin: eye -> muzzle, world axes, of the pose at the player's tick rotation + {@code off} (deg), tick ADS /
     * sprint, this frame's wall pull; muzzle on the reference pose. Null => no model or no {@code socket_muzzle}.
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
        if (!muzzleFrame(def, s, rig, reference, MUZZLE_FRAME)) return null;
        float yaw = p.getYRot(), pitch = p.getXRot(), roll = AhfStance.cameraRoll(p, 1);
        offsets(yaw, pitch, roll, yaw, pitch, roll, off, lead, Q, QA, QR);
        float e = ViewmodelMath.ease(ads);
        float es = ViewmodelMath.ease(sprint);
        Vector3f sway = ViewBob.sway(p.walkDist, ViewBob.amplitude(Minecraft.getInstance().options.bobView().get(),
                p.bob, e, swayAction, LocalGun.stanceFactor()), es, TIP);
        SHOT_POSE.pose(P_ADS, BUTT_ADS, pistolHold ? HIP_GRIP_ADS : null, POCKET, e, es, pull,
                tiltDrawn, sway, QA, QR, rig.buttNode >= 0, XS);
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
    private static void counterVanilla(LocalPlayer p, float pt, Matrix4f m) {
        float xBob = Mth.lerp(pt, p.xBobO, p.xBob);
        float yBob = Mth.lerp(pt, p.yBobO, p.yBob);
        m.rotateY(ViewmodelMath.rad(-(p.getViewYRot(pt) - yBob) * 0.1F))
                .rotateX(ViewmodelMath.rad(-(p.getViewXRot(pt) - xBob) * 0.1F));
    }

    /**
     * Full-ADS viewmodel + sight alignment ({@link SightAlign}) on the reference pose -> {@code out} (model -> view,
     * viewmodel units): active sight's aim frame onto the view axis, upright (aim point only: point on the axis, view
     * rolled by its cant), blended from the previous sight over {@link SightControl#SWITCH_S}. Aim: mounted sight
     * {@code sight.aimNode}, else gun {@code ads.aimNode}; top-level sight placement {@code aimOffset} /
     * {@code aimRotate} on top (MW, TACZ). Pack hip / sprint framing unused ({@link WeaponPose}).
     */
    private static void align(GunDef def, GunState s, GunRig rig, float now, Matrix4f out) {
        List<Sights.Sight> list = SightControl.list(def, s);
        int prev = SightControl.previous();
        float w = prev < 0 || prev >= list.size() ? 1 : SightControl.blend(now);
        OFF.zero();
        ROT.zero();
        for (int k = 0; k < 2; k++) {
            int i = k == 0 ? Math.min(Math.max(SightControl.active(), 0), list.size() - 1) : prev;
            float wk = k == 0 ? w : 1 - w;
            AIM[k] = NONE;
            CANT[k] = 0;
            if (wk == 0 || i < 0 || i >= list.size()) {
                continue;
            }
            Sights.Sight sight = list.get(i);
            CANT[k] = sight.cant();
            GunDef.Placement pl = topPlacement(def, s, sight);
            if (def.anchors() == null && !hinted(s, sight) && pl != null && pl.aimOffset() != null) {
                OFF.fma(wk, pl.aimOffset());
            }
            if (def.anchors() == null && !hinted(s, sight) && pl != null && pl.aimRotate() != null) {
                ROT.fma(wk, pl.aimRotate());
            }
            AIM[k] = aim(rig, list, i, FRAME[k], POINT[k]);
        }
        if (def.anchors() != null) {
            VM.identity();
        } else {
            ViewmodelMath.viewmodel(def.viewmodel(), 1, 0, OFF, ROT, VM);
        }
        ALIGN.blend(VM, AIM[0] == ORIENTED ? FRAME[0] : null, AIM[0] == POINT_ONLY ? POINT[0] : null, CANT[0],
                AIM[1] == ORIENTED ? FRAME[1] : null, AIM[1] == POINT_ONLY ? POINT[1] : null, CANT[1], w);
        ALIGN.apply(VM, 1, out);
    }

    /**
     * Sight {@code i} at full ADS, no sway, no switch blend: gun model space -> view, metres ({@link WeaponPose#ads};
     * {@link PipScope} frame F). {@link #REF_AIMS} = this frame's.
     */
    static Matrix4f aligned(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i, Matrix4f out) {
        float p = push(def, s, rig, list, i, PoseOverrides.effective(def));
        return alignedRaw(def, s, rig, list, i, out).translateLocal(0, 0, -p);
    }

    /** {@link #aligned} before the eye-relief push. */
    private static Matrix4f alignedRaw(GunDef def, GunState s, GunRig rig, List<Sights.Sight> list, int i,
                                       Matrix4f out) {
        Sights.Sight sight = list.get(i);
        GunDef.Placement pl = topPlacement(def, s, sight);
        if (def.anchors() != null) {
            VM.identity();
        } else {
            ViewmodelMath.viewmodel(def.viewmodel(), 1, 0, pl == null || hinted(s, sight) ? null : pl.aimOffset(),
                    pl == null || hinted(s, sight) ? null : pl.aimRotate(), VM);
        }
        int kind = aim(rig, list, i, FRAME[0], POINT[0]);
        ALIGN.solve(VM, kind == ORIENTED ? FRAME[0] : null, kind == POINT_ONLY ? POINT[0] : null, sight.cant());
        return WeaponPose.ads(ALIGN.apply(VM, 1, DRAW), rig.metres, rig.butt, out, TIP);
    }

    /**
     * Aim of sight {@code i} on the reference pose, gun model space. Iron: gun {@code ads.aimNode} frame. Mounted:
     * its {@link #REF_AIMS} point with the gun frame's axes rolled by the sight's cant (no gun frame: the point alone);
     * no point (placement {@code aimOffset} view) => {@link #NONE}. -> {@link #ORIENTED} ({@code frame}),
     * {@link #POINT_ONLY} ({@code point}) or {@link #NONE}.
     */
    private static int aim(GunRig rig, List<Sights.Sight> list, int i, Matrix4f frame, Vector3f point) {
        Sights.Sight sight = list.get(i);
        if (sight.path() == null) {
            if (rig.aim < 0) {
                return NONE;
            }
            if (rig.front >= 0) {
                ModelAnchors.lineFrame(reference[rig.aim], reference[rig.front], frame);
            } else {
                frame.set(reference[rig.aim]);
            }
            if (rig.cheek >= 0) {
                Vector3f rear = frame.getTranslation(new Vector3f());
                Vector3f cheek = reference[rig.cheek].getTranslation(new Vector3f());
                Vector3f forward = frame.transformDirection(new Vector3f(0, 0, -1)).normalize();
                frame.setTranslation(rear.fma(cheek.sub(rear).dot(forward), forward));
            }
            return ORIENTED;
        }
        int a = i - (list.getFirst().path() == null ? 1 : 0);
        if (a >= REF_AIMS.count || !REF_AIMS.valid[a]) {
            return NONE;
        }
        if (REF_AIMS.anchored[a]) {
            frame.set(REF_AIMS.eyeFrames[a]);
            return ORIENTED;
        }
        if (rig.aim < 0) {
            point.set(REF_AIMS.points[a]);
            return POINT_ONLY;
        }
        SightAlign.mounted(reference[rig.aim], REF_AIMS.points[a], sight.cant(), frame);
        return ORIENTED;
    }

    @Nullable
    private static GunDef.Placement topPlacement(GunDef def, GunState s, Sights.Sight sight) {
        return sight.path() != null && sight.path().size() == 1 ? placement(def, s, sight.path().getFirst()) : null;
    }

    private static boolean hinted(GunState s, Sights.Sight sight) {
        return sight.path() != null && !com.wf.mineassault.attach.Tree.mount(s.attachments(), sight.path())
                .def().alternateSights().isEmpty();
    }

    @Nullable
    private static GunDef.Placement placement(GunDef def, GunState s, Slot slot) {
        Mount fitted = s.attachments().get(slot);
        GunDef.SlotDef sd = def.slots().get(slot);
        return fitted == null || sd == null ? null : sd.placement().get(fitted.def().id());
    }

    /** Placement {@code hide} of fitted attachments; {@code show} not yet (TODO: default-hidden nodes). */
    private static int placementHides(GunRig rig, GunDef def, GunState s) {
        int n = 0;
        for (var en : s.attachments().entrySet()) {
            GunDef.SlotDef sd = def.slots().get(en.getKey());
            if (sd == null) {
                continue;
            }
            GunDef.Placement pl = sd.placement().get(en.getValue().def().id());
            if (pl == null) {
                continue;
            }
            for (String node : pl.hide()) {
                int slot = rig.slot(node);
                if (slot >= 0 && n < HIDE.length) {
                    HIDE[n++] = slot;
                }
            }
        }
        return n;
    }

    /** Move the actual viewmodel toward the camera until each arm's body end leaves the hand viewport. */
    private static void positionWeaponForArmCrop(GunRig rig, GunAnimator.Sample sample, Matrix4f renderMatrix,
                                                  Matrix4fc base, float fov, float aspect, Matrix4fc projection) {
        ArmViewPose.bodyAnchor(false, ARM_BODY_RIGHT);
        ArmViewPose.bodyAnchor(true, ARM_BODY_LEFT);
        ArmViewPose.debugBodyAnchor(false, fov, aspect, ARM_DEBUG_BODY_RIGHT);
        ArmViewPose.debugBodyAnchor(true, fov, aspect, ARM_DEBUG_BODY_LEFT);
        base.invertAffine(BASE_INVERSE);
        ARM_CROP_VIEW.set(BASE_INVERSE).mul(renderMatrix);
        float originalZ = ARM_CROP_VIEW.m32();
        float targetCorrection = ArmCropCorrection.required(ArmCropCorrection.MAX_METRES, correction -> {
            ARM_CROP_VIEW.m32(originalZ + (float) correction);
            rig.resolveArmTargets(ARM_CROP_VIEW, sample);
            return ArmViewPose.armEndVisible(projection, rig.playerArmHandView(0), ARM_BODY_RIGHT,
                    ARM_END, ARM_END_DIRECTION, ARM_CLIP)
                    || ArmViewPose.armEndVisible(projection, rig.playerArmHandView(1), ARM_BODY_LEFT,
                    ARM_END, ARM_END_DIRECTION, ARM_CLIP);
        });
        float appliedCorrection = ARM_CROP_SMOOTHER.update(targetCorrection, System.nanoTime());
        ARM_CROP_VIEW.m32(originalZ + appliedCorrection);
        rig.resolveArmTargets(ARM_CROP_VIEW, sample);
        renderMatrix.set(base).mul(ARM_CROP_VIEW);
        rig.playerArmDepthCorrection(appliedCorrection);
    }

    /** Draw uniformly half-scale player arms backward from gun contact points; the wrist remains gun-anchored. */
    private static void arms(LocalPlayer p, GunRig rig, Matrix4f base, Matrix4f renderMatrix,
                             MultiBufferSource buffers, int light) {
        if (!(Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(p) instanceof PlayerRenderer r)) {
            return;
        }
        PlayerModel<AbstractClientPlayer> model = r.getModel();
        ResourceLocation skin = p.getSkin().texture();
        base.invertAffine(BASE_INVERSE);
        rig.playerArmWristView(0, BASE_INVERSE, renderMatrix, ARM_WRIST);
        ArmViewPose.debugElbow(ARM_DEBUG_BODY_RIGHT, ARM_WRIST, ArmIk.RIGHT_POLE, ARM_RIGHT_ELBOW,
                ARM_DIRECTION, ARM_POLE_SCRATCH);
        ARM_RIGHT_PALM.set(ARM_WRIST);
        rig.playerArmWristView(1, BASE_INVERSE, renderMatrix, ARM_WRIST);
        ArmViewPose.debugElbow(ARM_DEBUG_BODY_LEFT, ARM_WRIST, ArmIk.LEFT_POLE, ARM_LEFT_ELBOW,
                ARM_DIRECTION, ARM_POLE_SCRATCH);
        NodePoints.captureArmBones(base, ARM_DEBUG_BODY_RIGHT, ARM_RIGHT_ELBOW, ARM_RIGHT_PALM,
                ARM_DEBUG_BODY_LEFT, ARM_LEFT_ELBOW, ARM_WRIST);
        VertexConsumer solid = buffers.getBuffer(RenderType.entitySolid(skin));
        drawPlayerArm(model.rightArm, 0, rig, base, renderMatrix, solid, light);
        drawPlayerArm(model.leftArm, 1, rig, base, renderMatrix, solid, light);
        VertexConsumer sleeves = buffers.getBuffer(RenderType.entityTranslucent(skin));
        if (p.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE)) {
            drawPlayerArm(model.rightSleeve, 0, rig, base, renderMatrix, sleeves, light);
        }
        if (p.isModelPartShown(PlayerModelPart.LEFT_SLEEVE)) {
            drawPlayerArm(model.leftSleeve, 1, rig, base, renderMatrix, sleeves, light);
        }
    }

    private static void drawPlayerArm(ModelPart part, int side, GunRig rig, Matrix4f base,
                                      Matrix4f renderMatrix, VertexConsumer vc, int light) {
        rig.playerArmWristView(side, BASE_INVERSE, renderMatrix, ARM_WRIST);
        ArmViewPose.fromWristBackToShoulder(ARM_WRIST, side == 0 ? ARM_BODY_RIGHT : ARM_BODY_LEFT,
                ARM_POSE, ARM_DIRECTION, ARM_ROTATION);
        PoseStack.Pose pose = ARM.last();
        pose.pose().set(base).mul(ARM_POSE);
        pose.pose().normalize3x3(pose.normal());
        draw(part, vc, light);
    }

    /** Part posed at the origin, restored after. */
    private static void draw(ModelPart part, VertexConsumer vc, int light) {
        float x = part.x, y = part.y, z = part.z, xr = part.xRot, yr = part.yRot, zr = part.zRot;
        float xs = part.xScale, ys = part.yScale, zs = part.zScale;
        boolean vis = part.visible;
        part.setPos(0, 0, 0);
        part.setRotation(0, 0, 0);
        part.xScale = part.yScale = part.zScale = 1;
        part.visible = true;
        part.render(ARM, vc, light, OverlayTexture.NO_OVERLAY);
        part.setPos(x, y, z);
        part.setRotation(xr, yr, zr);
        part.xScale = xs;
        part.yScale = ys;
        part.zScale = zs;
        part.visible = vis;
    }

    /** World zoom (configured FOV); hand projection = this frame's world FOV. */
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (LocalGun.held() == null) {
            return;
        }
        if (e.usedConfiguredFov()) {
            e.setFOV(e.getFOV() / LocalGun.zoom((float) e.getPartialTick()));
            worldFov = (float) e.getFOV();
        } else {
            e.setFOV(worldFov);
            handFov = worldFov;
        }
    }
}
