package com.wf.mineassault.camera.client;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.camera.CameraItem;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.CameraDef;
import com.wf.mineassault.view.GunModels;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.wflib.core.api.WFLib;
import com.wf.wflib.photo.api.client.CameraScreen;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * First-person camera: both hands on the body ({@code grip_right} on the grip, {@code grip_left} cupping it), the
 * screen toward the eye and the lens away. The back screen is the live view ({@link CameraScreen}); the lens stages
 * extend with zoom and the shutter button dips on a shot. Scoped in, the camera comes up to the eye and is not drawn:
 * the viewfinder ({@link LocalCamera#renderOverlay}) takes over.
 */
public final class CameraViewmodel {
    private static final Vector3f LOWERED = new Vector3f(0.10f, -0.70f, -0.30f);
    private static final Vector3f HIP = new Vector3f(0.13f, -0.06f, -0.65f);
    private static final Vector3f RAISED = new Vector3f(0.0f, -0.02f, -0.22f);
    /** Lens stages out at full zoom, model metres. */
    private static final float[] EXTEND = {0.006f, 0.013f, 0.021f};
    private static final ResourceLocation STILL = ResourceLocation.fromNamespaceAndPath(WFLib.MODID,
            "textures/item/camera_screen.png");

    private static final Map<CameraDef, Rig> RIGS = new IdentityHashMap<>();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f T = new Matrix4f();
    private static final Matrix4f M = new Matrix4f();
    private static final Matrix4f UPPER = new Matrix4f();
    private static final Matrix4f LOWER = new Matrix4f();
    private static final Vector3f[] WRIST = {new Vector3f(), new Vector3f()};
    private static final Vector3f[] SHOULDER = {new Vector3f(), new Vector3f()};
    private static final Vector3f ELBOW = new Vector3f();

    private CameraViewmodel() {
    }

    private static final class Rig {
        final GemRenderGltfModel model;
        final NodeTable table;
        final float[] scratch;
        final Matrix4f[] palette;
        @Nullable
        final float[] morphs;
        final GltfPose.Scratch pose = new GltfPose.Scratch();
        final int[] grip = new int[2];
        final int shutter;
        final int[] lens = new int[3];

        Rig(GemRenderGltfModel model, SemanticRig semantic) {
            this.model = model;
            table = model.layout().nodeTable();
            scratch = table.newScratch();
            palette = model.newPalette();
            morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
            grip[0] = table.slotOfName(semantic.require(RigRole.GRIP_RIGHT).gltfNodeName());
            grip[1] = table.slotOfName(semantic.require(RigRole.GRIP_LEFT).gltfNodeName());
            shutter = table.slotOfName("shutter");
            for (int i = 0; i < 3; i++) {
                lens[i] = table.slotOfName("lens_" + (i + 1));
            }
        }

        void pose(float zoomT, float press) {
            table.resetToRest(scratch);
            if (shutter >= 0) {
                table.setTranslation(scratch, shutter, 0, -0.0015f * press, 0);
            }
            for (int i = 0; i < 3; i++) {
                if (lens[i] >= 0) {
                    table.setTranslation(scratch, lens[i], 0, 0, EXTEND[i] * zoomT);
                }
            }
            GltfPose.evaluate(model.layout(), scratch, palette, model.morphs(), morphs, pose);
        }
    }

    @Nullable
    private static Rig rig(CameraDef def) {
        GemRenderGltfModel m = GunModels.model(def.display().model());
        SemanticRig semantic = MineAssault.content().semanticRigs().get(def.id());
        if (m == null || semantic == null) {
            return null;
        }
        Rig r = RIGS.get(def);
        if (r == null || r.model != m) {
            r = new Rig(m, semantic);
            RIGS.put(def, r);
        }
        return r;
    }

    public static void onReload() {
        RIGS.clear();
    }

    public static void onRenderHand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof CameraItem item)) {
            return;
        }
        e.setCanceled(true);
        if (e.getHand() == InteractionHand.OFF_HAND) {
            return;
        }
        float pt = e.getPartialTick();
        float raise = LocalCamera.smooth(LocalCamera.lerp(pt, LocalCamera.raiseO, LocalCamera.raise));
        PlayerArms arms = PlayerArms.get();
        CameraDef def = item.def();
        Rig rig = rig(def);
        if (arms == null || rig == null || raise > 0.55f) {
            return;       // scoped in: the camera is at the eye and the viewfinder is drawn instead
        }
        float equip = LocalCamera.smooth(LocalCamera.lerp(pt, LocalCamera.equipO, LocalCamera.equip));
        float press = LocalCamera.lerp(pt, LocalCamera.pressO, LocalCamera.press);
        float zoom = LocalCamera.lerp(pt, LocalCamera.zoomO, LocalCamera.zoom);
        float zoomT = def.zoomMax() > 1 ? (zoom - 1) / (def.zoomMax() - 1) : 0;

        Vector3f pos = new Vector3f(LOWERED).lerp(HIP, equip).lerp(RAISED, raise / 0.55f);
        pos.y -= 0.012f * press;
        pos.z += 0.015f * press;
        Quaternionf rot = new Quaternionf().rotateX(-0.22f * (1 - raise)).rotateY((float) Math.PI);
        float mpu = def.metresPerUnit();
        rig.pose(zoomT, press);

        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, pt, VIEW);
        T.identity().translate(pos).rotate(rot).scale(mpu);
        M.set(VIEW).mul(T);
        int light = e.getPackedLight();
        CameraScreen.request(def.fov() / zoom);
        CameraScreen.readout(zoom, def.zoomMax());
        CameraScreen.flash(LocalCamera.lerp(pt, LocalCamera.flashO, LocalCamera.flash));
        boolean live = CameraScreen.live();
        DirectRenderer.submit(rig.model, rig.palette, rig.morphs, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null, new TextureSlots() {
                    @Override
                    public ResourceLocation texture(String slot) {
                        return "screen".equals(slot) ? (live ? CameraScreen.texture() : STILL) : null;
                    }

                    @Override
                    public boolean emissive(String slot) {
                        return "screen".equals(slot);
                    }
                });

        ArmViewPose.shoulder(false, SHOULDER[0]);
        ArmViewPose.shoulder(true, SHOULDER[1]);
        for (int side = 0; side < 2; side++) {
            Matrix4f g = rig.palette[rig.grip[side]];
            T.transformPosition(g.getTranslation(new Vector3f()), WRIST[side]);
            Quaternionf hand = new Quaternionf(rot).mul(g.getUnnormalizedRotation(new Quaternionf()).normalize());
            // No hand frame: the elbow follows reach alone, so the arms run straight out to the body's lower corners.
            float twist = ArmViewPose.solve(WRIST[side], null, SHOULDER[side],
                    side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE, arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(hand, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, light, 0xFFFFFFFF, p);
    }
}
