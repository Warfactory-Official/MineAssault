package com.wf.mineassault.client.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.asset.GemRenderModels;
import com.wf.gemrender.texture.VariantUv;
import com.wf.wflib.anim.ArmLimits;
import com.wf.wflib.artifact.detect.Bolts;
import com.wf.wflib.artifact.detect.DetectorItem;
import com.wf.wflib.artifact.detect.DetectorTier;
import com.wf.wflib.artifact.detect.client.DetectorAnim;
import com.wf.wflib.artifact.detect.client.DetectorClient;
import com.wf.wflib.client.view.ArmViewPose;
import com.wf.wflib.client.view.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * STALKER's way of walking the Zone, first person on the arm rig: an artefact detector in the left hand on DAR's baked
 * hand and device clips ({@link DetectorAnim}: draw, idle, walk, sprint, raised to read on use, holster), its face live (the Echo's lights blink with each beep, the Bear's LEDs point at the nearest artefact, the Veles' screen
 * shows a blip for each), and bolts in the right, flicked ahead with a throw. Takes the hand pass when the main hand is
 * free for it (empty, bolts, a detector) and a detector or bolts are out; guns and grenades keep theirs.
 */
public final class ZoneHandsViewmodel {
    private ZoneHandsViewmodel() {
    }

    // View-space targets (m: +X right, +Y up, -Z ahead).
    /** Right fist with a bolt, ready. */
    static final Vector3fc BOLT_HELD = new Vector3f(0.17F, -0.23F, -0.36F);
    static final Vector3fc BOLT_DOWN = new Vector3f(0.22F, -0.72F, -0.16F);
    /** The flick: from up by the shoulder out ahead and up. */
    static final Vector3fc BOLT_COCKED = new Vector3f(0.24F, -0.04F, -0.24F);
    static final Vector3fc BOLT_RELEASE = new Vector3f(0.07F, 0.02F, -0.60F);
    /** An idle arm out of sight. */
    static final Vector3fc PARK_RIGHT = new Vector3f(0.26F, -0.80F, -0.12F);
    static final Vector3fc PARK_LEFT = new Vector3f(-0.26F, -0.80F, -0.12F);
    static final float LIFT_S = 0.4F;
    static final float LOWER_S = 0.3F;

    private static final ResourceLocation QUAD = ResourceLocation.fromNamespaceAndPath("wflib",
            "models/artifact/core.glb");
    private static final ResourceLocation BLIP = ResourceLocation.fromNamespaceAndPath("wflib",
            "textures/detector/blip.png");

    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f M = new Matrix4f();
    /** The detector's face: x right, y out, -z ahead ({@link DetectorAnim#faceFrame}). */
    private static final Matrix4f FACE = new Matrix4f();
    private static final Quaternionf LEFT_HAND = new Quaternionf();
    private static final Matrix4f UPPER = new Matrix4f();
    private static final Matrix4f LOWER = new Matrix4f();
    private static final Vector3f[] WRIST = {new Vector3f(), new Vector3f()};
    private static final Vector3f[] SHOULDER = {new Vector3f(), new Vector3f()};
    private static final Vector3f ELBOW = new Vector3f();

    private static float boltLift;
    /** Bolt sprite edge, m. */
    private static final float BOLT_SPRITE = 0.09F;
    private static final PoseStack BOLT_POSE = new PoseStack();
    private static long lastNanos;

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || e.isCanceled()) {
            return;
        }
        ItemStack main = p.getMainHandItem();
        ItemStack off = p.getOffhandItem();
        boolean bolts = Bolts.isBolt(main);
        DetectorTier detector = off.getItem() instanceof DetectorItem d ? d.tier()
                : main.getItem() instanceof DetectorItem d ? d.tier() : null;
        boolean mainFree = main.isEmpty() || bolts || main.getItem() instanceof DetectorItem;
        if (!mainFree || (detector == null && !bolts && DetectorAnim.shown() == null && boltLift <= 0.0F)) {
            return;
        }
        e.setCanceled(true);
        if (e.getHand() == InteractionHand.OFF_HAND || mc.getCameraEntity() != p) {
            return;
        }
        float dt = step();
        DetectorAnim.update(p, detector, detector != null && !bolts && mc.options.keyUse.isDown(),
                bolts && p.getCooldowns().isOnCooldown(main.getItem()), dt);
        boltLift = approach(boltLift, bolts, dt);
        PlayerArms arms = PlayerArms.get();
        if (arms == null) {
            return;
        }
        float pt = e.getPartialTick();
        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, pt, VIEW);
        int light = e.getPackedLight();
        float t = (p.tickCount + pt) / 20.0F;
        // A slow breath, more when walking.
        float sway = 0.004F * Mth.sin(t * 1.3F) + 0.012F * Mth.sin(p.walkDist * 2.2F) * Mth.clamp(p.walkDist
                - p.walkDistO, 0.0F, 1.0F) * 6.0F;

        ArmViewPose.shoulder(false, SHOULDER[0]);
        ArmViewPose.shoulder(true, SHOULDER[1]);

        // Left: the detector, on DAR's baked hand clips.
        DetectorTier shown = DetectorAnim.shown();
        if (shown != null) {
            DetectorAnim.left(WRIST[1], LEFT_HAND);
            drawDetector(shown, light, p);
        } else {
            WRIST[1].set(PARK_LEFT);
        }

        // Right: bolts, flicked ahead on a throw.
        if (boltLift > 0.0F) {
            float throwT = 1.0F - p.getCooldowns().getCooldownPercent(main.getItem(), pt);
            boolean throwing = bolts && throwT < 1.0F && p.getCooldowns().isOnCooldown(main.getItem());
            boolean inHand = true;
            if (throwing) {
                if (throwT < 0.18F) {
                    WRIST[0].set(BOLT_COCKED).lerp(BOLT_RELEASE, ease(throwT / 0.18F));
                    inHand = throwT < 0.1F;
                } else if (throwT < 0.55F) {
                    WRIST[0].set(BOLT_RELEASE).lerp(BOLT_DOWN, ease((throwT - 0.18F) / 0.37F));
                    inHand = false;
                } else {
                    // The next bolt, out of the pouch and up.
                    WRIST[0].set(BOLT_DOWN).lerp(BOLT_HELD, ease((throwT - 0.55F) / 0.45F));
                }
            } else {
                WRIST[0].set(BOLT_DOWN).lerp(BOLT_HELD, ease(boltLift)).add(0.0F, -sway, 0.0F);
            }
            if (inHand) {
                drawBolt(main, WRIST[0], throwing ? throwT : 0.0F, light, e.getMultiBufferSource(), p);
            }
        } else {
            WRIST[0].set(PARK_RIGHT);
        }

        for (int side = 0; side < 2; side++) {
            Quaternionf hand = side == 1 && shown != null ? LEFT_HAND : null;
            float twist = ArmViewPose.solve(WRIST[side], hand, SHOULDER[side],
                    side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE, arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(hand, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, light, 0xFFFFFFFF, p);
    }

    private static void drawDetector(DetectorTier tier, int light, LocalPlayer p) {
        GemRenderGltfModel model = DetectorClient.model(tier);
        if (model == null) {
            return;
        }
        DetectorAnim.device(VIEW, M);
        boolean lit = DetectorClient.flash() > 0.3F;
        DirectRenderer.submit(model, DetectorAnim.blend(), M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                DirectPass.HAND, VariantUv.NONE, DetectorClient.slots(tier, lit));
        if (DetectorAnim.state() == DetectorAnim.State.HIDE) {
            return;
        }
        DetectorClient.faceDrawnOnDevice();
        DetectorAnim.Face face = DetectorAnim.face(tier);
        if (face == null || DetectorAnim.faceFrame(face, M, FACE) == null) {
            return;
        }
        switch (tier.display) {
            case DIRECTION -> bearFace(face, p, light);
            case SCREEN -> velesFace(tier, face, p, light);
            case LED -> {
            }
        }
    }

    /** The Bear's eight face LEDs; the one toward the nearest artefact lit, brighter on each beep. */
    private static void bearFace(DetectorAnim.Face face, LocalPlayer p, int light) {
        var heard = DetectorClient.heard();
        if (heard.isEmpty()) {
            return;
        }
        Vec3 to = heard.get(0).subtract(p.position());
        double yaw = Math.toRadians(p.getYRot());
        double right = -to.x * Math.cos(yaw) - to.z * Math.sin(yaw);
        double ahead = -to.x * Math.sin(yaw) + to.z * Math.cos(yaw);
        double angle = Math.atan2(right, ahead);
        int led = Math.floorMod(Math.round((float) (angle / (Math.PI / 4.0D))), 8);
        double a = led * Math.PI / 4.0D;
        dot((float) Math.sin(a) * face.half() * 0.8F, -(float) Math.cos(a) * face.half() * 0.8F,
                0.003F + 0.002F * DetectorClient.flash(), light);
    }

    /** The Veles' screen: a blip per artefact heard, ahead up the screen, scaled to the detector's reach. */
    private static void velesFace(DetectorTier tier, DetectorAnim.Face face, LocalPlayer p, int light) {
        double yaw = Math.toRadians(p.getYRot());
        float k = face.half() / (float) tier.radius;
        dot(0.0F, 0.0F, 0.0025F, light);
        for (Vec3 at : DetectorClient.heard()) {
            Vec3 to = at.subtract(p.position());
            double right = -to.x * Math.cos(yaw) - to.z * Math.sin(yaw);
            double ahead = -to.x * Math.sin(yaw) + to.z * Math.cos(yaw);
            float fx = Mth.clamp((float) -right * k, -face.half(), face.half());
            float fz = -Mth.clamp((float) ahead * k, -face.half(), face.half());
            dot(fx, fz, 0.004F + 0.002F * DetectorClient.flash(), light);
        }
    }

    /** A glowing dot lying on the detector's face ({@link #FACE}) at {@code x} right, {@code -z} ahead. */
    private static void dot(float x, float z, float size, int light) {
        GemRenderGltfModel quad = GemRenderModels.handle(QUAD).get();
        if (quad == null) {
            return;
        }
        Matrix4f m = new Matrix4f(FACE).translate(x, 0.0008F, z).rotateX((float) (-Math.PI / 2.0D)).scale(size);
        DirectRenderer.submit(quad, null, 0, m, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF, DirectPass.HAND,
                VariantUv.NONE, new TextureSlots() {
                    @Override
                    public ResourceLocation texture(String slot) {
                        return BLIP;
                    }

                    @Override
                    public boolean emissive(String slot) {
                        return true;
                    }
                });
    }

    /** The held bolt's own sprite (a GregTech bolt as GregTech's), across the fingers; spun forward as it leaves. */
    private static void drawBolt(ItemStack stack, Vector3f fist, float throwT, int light, MultiBufferSource buffers,
                                 LocalPlayer p) {
        M.set(VIEW).translate(fist).translate(-0.01F, 0.035F, -0.015F).rotateX(-0.5F - throwT * 6.0F)
                .rotateZ(0.6F).scale(BOLT_SPRITE);
        BOLT_POSE.last().pose().set(M);
        BOLT_POSE.last().normal().set(new Matrix3f(M).invert().transpose());
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light,
                OverlayTexture.NO_OVERLAY, BOLT_POSE, buffers, p.level(), 0);
    }

    private static float step() {
        long now = System.nanoTime();
        float dt = lastNanos == 0L ? 0.0F : Math.min((now - lastNanos) * 1.0E-9F, 0.1F);
        lastNanos = now;
        return dt;
    }

    private static float approach(float v, boolean up, float dt) {
        return up ? Math.min(1.0F, v + dt / LIFT_S) : Math.max(0.0F, v - dt / LOWER_S);
    }

    private static float ease(float x) {
        float c = Mth.clamp(x, 0.0F, 1.0F);
        return c * c * (3.0F - 2.0F * c);
    }
}
