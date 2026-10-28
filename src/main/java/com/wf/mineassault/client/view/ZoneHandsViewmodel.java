package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.asset.GemRenderModels;
import com.wf.gemrender.texture.VariantUv;
import com.wf.wflib.anim.ArmLimits;
import com.wf.wflib.artifact.detect.BoltItem;
import com.wf.wflib.artifact.detect.DetectorItem;
import com.wf.wflib.artifact.detect.DetectorTier;
import com.wf.wflib.artifact.detect.client.DetectorClient;
import com.wf.wflib.client.view.ArmViewPose;
import com.wf.wflib.client.view.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * STALKER's way of walking the Zone, first person on the arm rig: an artefact detector held up in the left hand, its
 * face live (the Echo's lights blink with each beep, the Bear's LEDs point at the nearest artefact, the Veles' screen
 * shows a blip for each), and bolts in the right, flicked ahead with a throw. Takes the hand pass when the main hand is
 * free for it (empty, bolts, a detector) and a detector or bolts are out; guns and grenades keep theirs.
 */
public final class ZoneHandsViewmodel {
    private ZoneHandsViewmodel() {
    }

    // View-space targets (m: +X right, +Y up, -Z ahead).
    /** Left fist with the detector up: low left, close enough to read its face. */
    static final Vector3fc DETECTOR_HELD = new Vector3f(-0.15F, -0.21F, -0.34F);
    static final Vector3fc DETECTOR_DOWN = new Vector3f(-0.22F, -0.72F, -0.16F);
    /** Right fist with a bolt, ready. */
    static final Vector3fc BOLT_HELD = new Vector3f(0.17F, -0.23F, -0.36F);
    static final Vector3fc BOLT_DOWN = new Vector3f(0.22F, -0.72F, -0.16F);
    /** The flick: from up by the shoulder out ahead and up. */
    static final Vector3fc BOLT_COCKED = new Vector3f(0.24F, -0.04F, -0.24F);
    static final Vector3fc BOLT_RELEASE = new Vector3f(0.07F, 0.02F, -0.60F);
    /** An idle arm out of sight. */
    static final Vector3fc PARK_RIGHT = new Vector3f(0.26F, -0.80F, -0.12F);
    static final Vector3fc PARK_LEFT = new Vector3f(-0.26F, -0.80F, -0.12F);
    /** The detector's middle from the left fist (it is held by its lower end), view space. */
    static final Vector3fc DETECTOR_ABOVE_FIST = new Vector3f(0.02F, 0.065F, -0.02F);
    /** STALKER's HUD models lie flat in view space: pitched up so the face looks back at the eye. */
    static final float DETECTOR_PITCH = (float) Math.toRadians(62.0F);
    static final float LIFT_S = 0.4F;
    static final float LOWER_S = 0.3F;

    /** Where each detector's face is, model space (m): centre x/z, half size, the face's height. */
    private record Face(float cx, float cz, float half, float y) {
    }

    private static final Face BEAR_FACE = new Face(-0.0015F, -0.0075F, 0.034F, 0.0215F);
    private static final Face VELES_FACE = new Face(-0.002F, -0.0095F, 0.03F, 0.0235F);
    private static final ResourceLocation QUAD = ResourceLocation.fromNamespaceAndPath("wflib",
            "models/artifact/core.glb");
    private static final ResourceLocation BLIP = ResourceLocation.fromNamespaceAndPath("wflib",
            "textures/detector/blip.png");

    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f M = new Matrix4f();
    private static final Matrix4f UPPER = new Matrix4f();
    private static final Matrix4f LOWER = new Matrix4f();
    private static final Vector3f[] WRIST = {new Vector3f(), new Vector3f()};
    private static final Vector3f[] SHOULDER = {new Vector3f(), new Vector3f()};
    private static final Vector3f ELBOW = new Vector3f();

    private static float detectorLift;
    private static float boltLift;
    private static DetectorTier shownDetector;
    private static long lastNanos;

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || e.isCanceled()) {
            return;
        }
        ItemStack main = p.getMainHandItem();
        ItemStack off = p.getOffhandItem();
        boolean bolts = main.getItem() instanceof BoltItem;
        DetectorTier detector = off.getItem() instanceof DetectorItem d ? d.tier()
                : main.getItem() instanceof DetectorItem d ? d.tier() : null;
        boolean mainFree = main.isEmpty() || bolts || main.getItem() instanceof DetectorItem;
        if (!mainFree || (detector == null && !bolts && detectorLift <= 0.0F && boltLift <= 0.0F)) {
            return;
        }
        e.setCanceled(true);
        if (e.getHand() == InteractionHand.OFF_HAND || mc.getCameraEntity() != p) {
            return;
        }
        float dt = step();
        detectorLift = approach(detectorLift, detector != null, dt);
        boltLift = approach(boltLift, bolts, dt);
        if (detector != null) {
            shownDetector = detector;
        }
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

        // Left: the detector, up and reading.
        if (detectorLift > 0.0F && shownDetector != null) {
            float k = ease(detectorLift);
            WRIST[1].set(DETECTOR_DOWN).lerp(DETECTOR_HELD, k).add(0.0F, sway, 0.0F);
            drawDetector(shownDetector, WRIST[1], k, light, p);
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
                drawBolt(WRIST[0], throwing ? throwT : 0.0F, light);
            }
        } else {
            WRIST[0].set(PARK_RIGHT);
        }

        for (int side = 0; side < 2; side++) {
            float twist = ArmViewPose.solve(WRIST[side], null, SHOULDER[side],
                    side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE, arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(null, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, light, 0xFFFFFFFF, p);
    }

    private static void drawDetector(DetectorTier tier, Vector3f fist, float lift, int light, LocalPlayer p) {
        GemRenderGltfModel model = DetectorClient.model(tier);
        if (model == null) {
            return;
        }
        // Tipped back as it comes up, so it rises face-first.
        float pitch = DETECTOR_PITCH * (0.6F + 0.4F * lift);
        M.set(VIEW).translate(fist).translate(DETECTOR_ABOVE_FIST).rotateY((float) Math.toRadians(12.0F))
                .rotateX(pitch);
        boolean lit = DetectorClient.flash() > 0.3F;
        DirectRenderer.submit(model, null, 0, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF, DirectPass.HAND,
                VariantUv.NONE, DetectorClient.slots(tier, lit));
        if (lift > 0.5F) {
            DetectorClient.faceDrawnOnDevice();
            switch (tier.display) {
                case DIRECTION -> bearFace(tier, p, light);
                case SCREEN -> velesFace(tier, p, light);
                case LED -> {
                }
            }
        }
    }

    /** The Bear's eight face LEDs; the one toward the nearest artefact lit, brighter on each beep. */
    private static void bearFace(DetectorTier tier, LocalPlayer p, int light) {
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
        float fx = BEAR_FACE.cx() + (float) Math.sin(a) * BEAR_FACE.half() * 0.8F;
        float fz = BEAR_FACE.cz() - (float) Math.cos(a) * BEAR_FACE.half() * 0.8F;
        dot(fx, BEAR_FACE.y(), fz, 0.006F + 0.004F * DetectorClient.flash(), light);
    }

    /** The Veles' screen: a blip per artefact heard, ahead up the screen, scaled to the detector's reach. */
    private static void velesFace(DetectorTier tier, LocalPlayer p, int light) {
        double yaw = Math.toRadians(p.getYRot());
        float k = VELES_FACE.half() / (float) tier.radius;
        dot(VELES_FACE.cx(), VELES_FACE.y(), VELES_FACE.cz(), 0.0025F, light);
        for (Vec3 at : DetectorClient.heard()) {
            Vec3 to = at.subtract(p.position());
            double right = -to.x * Math.cos(yaw) - to.z * Math.sin(yaw);
            double ahead = -to.x * Math.sin(yaw) + to.z * Math.cos(yaw);
            float fx = VELES_FACE.cx() + Mth.clamp((float) -right * k, -VELES_FACE.half(), VELES_FACE.half());
            float fz = VELES_FACE.cz() - Mth.clamp((float) ahead * k, -VELES_FACE.half(), VELES_FACE.half());
            dot(fx, VELES_FACE.y(), fz, 0.004F + 0.002F * DetectorClient.flash(), light);
        }
    }

    /** A glowing dot lying on the detector's face ({@link #M}: the detector's model frame). */
    private static void dot(float x, float y, float z, float size, int light) {
        GemRenderGltfModel quad = GemRenderModels.handle(QUAD).get();
        if (quad == null) {
            return;
        }
        Matrix4f m = new Matrix4f(M).translate(x, y + 0.0008F, z).rotateX((float) (-Math.PI / 2.0D)).scale(size);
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

    private static void drawBolt(Vector3f fist, float throwT, int light) {
        GemRenderGltfModel model = DetectorClient.boltModel();
        if (model == null) {
            return;
        }
        // Held across the fingers, end up; spun forward as it leaves.
        M.set(VIEW).translate(fist).translate(-0.01F, 0.035F, -0.015F).rotateX(-0.5F - throwT * 6.0F)
                .rotateZ(0.6F);
        DirectRenderer.submit(model, null, 0, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF, DirectPass.HAND,
                VariantUv.NONE, DetectorClient.boltSlots());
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
