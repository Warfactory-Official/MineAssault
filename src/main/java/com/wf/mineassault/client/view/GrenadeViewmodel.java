package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.Hinge;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.client.grenade.GrenadePose;
import com.wf.mineassault.item.GrenadeItem;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.wflib.client.view.ArmViewPose;
import com.wf.wflib.client.view.PlayerArms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * First-person grenade: model at the right fist ({@code grip_right} = fist end), pose from {@link GrenadePose}; left
 * fist blended onto {@code pin} by {@link GrenadePose.Frame#onPin}, else parked below the view. Pin hidden once out; spoon swung by
 * {@link Hinge#partial} rest -> {@code spoon_released}, hidden once off.
 */
public final class GrenadeViewmodel {

    private static final Map<GrenadeDef, Rig> RIGS = new IdentityHashMap<>();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f M = new Matrix4f();
    private static final Matrix4f UPPER = new Matrix4f();
    private static final Matrix4f LOWER = new Matrix4f();
    private static final Vector3f[] WRIST = {new Vector3f(), new Vector3f()};
    private static final Vector3f[] SHOULDER = {new Vector3f(), new Vector3f()};
    private static final Vector3f ELBOW = new Vector3f();
    private static final Quaternionf HAND = new Quaternionf();
    private static final Quaternionf TURN = new Quaternionf();
    private static final GrenadePose.Frame FRAME = new GrenadePose.Frame();

    private GrenadeViewmodel() {
    }

    /** Model + palette with pin / spoon state applied. */
    static final class Rig {
        final GemRenderGltfModel model;
        final NodeTable table;
        final float[] scratch;
        final Matrix4f[] palette;
        @Nullable
        final float[] morphs;
        final GltfPose.Scratch pose = new GltfPose.Scratch();
        final int grip;
        final int pin;
        final int spoon;
        /** Spoon released relative to rest, parent space; null = no spoon. */
        @Nullable
        final Matrix4f spoonMotion;
        @Nullable
        final Matrix4f spoonRest;

        Rig(GemRenderGltfModel model, SemanticRig semantic) {
            this.model = model;
            table = model.layout().nodeTable();
            scratch = table.newScratch();
            palette = model.newPalette();
            morphs = model.morphs().isEmpty() ? null : new float[model.morphs().blockFloats()];
            grip = slot(semantic, RigRole.GRIP_RIGHT);
            pin = slot(semantic, RigRole.PIN);
            if (semantic.has(RigRole.SPOON)) {
                spoon = slot(semantic, RigRole.SPOON);
                spoonRest = semantic.require(RigRole.SPOON).localTransform();
                spoonMotion = semantic.require(RigRole.SPOON_RELEASED).localTransform()
                        .mul(new Matrix4f(spoonRest).invertAffine());
            } else {
                spoon = -1;
                spoonRest = null;
                spoonMotion = null;
            }
        }

        private int slot(SemanticRig semantic, RigRole role) {
            int s = table.slotOfName(semantic.require(role).gltfNodeName());
            if (s < 0) {
                throw new IllegalStateException("grenade " + role.key() + " absent from loaded model");
            }
            return s;
        }

        void pose(boolean pinOut, float spoonT) {
            table.resetToRest(scratch);
            if (pinOut) {
                table.setScale(scratch, pin, 0, 0, 0);
            }
            if (spoon >= 0) {
                if (spoonT >= 1) {
                    table.setScale(scratch, spoon, 0, 0, 0);
                } else if (spoonT > 0) {
                    Matrix4f local = Hinge.partial(spoonMotion, spoonT, new Matrix4f()).mul(spoonRest);
                    Vector3f t = local.getTranslation(new Vector3f());
                    Quaternionf q = local.getUnnormalizedRotation(new Quaternionf()).normalize();
                    table.setTranslation(scratch, spoon, t.x, t.y, t.z);
                    table.setRotation(scratch, spoon, q);
                }
            }
            GltfPose.evaluate(model.layout(), scratch, palette, model.morphs(), morphs, pose);
        }
    }

    @Nullable
    static Rig rig(GrenadeDef def) {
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
        if (p == null || !(p.getMainHandItem().getItem() instanceof GrenadeItem item)) {
            return;
        }
        e.setCanceled(true);
        if (e.getHand() == InteractionHand.OFF_HAND) {
            return;
        }
        float pt = e.getPartialTick();
        GrenadePose.frame(pt, FRAME);
        PlayerModel<AbstractClientPlayer> body = mc.getEntityRenderDispatcher().getRenderer(p)
                instanceof PlayerRenderer r ? r.getModel() : null;
        PlayerArms arms = PlayerArms.get();
        Rig rig = rig(item.def());
        if (body == null || arms == null) {
            return;
        }
        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, pt, VIEW);
        int light = e.getPackedLight();
        ArmViewPose.shoulder(body.rightArm, SHOULDER[0]);
        ArmViewPose.shoulder(body.leftArm, SHOULDER[1]);
        WRIST[0].set(FRAME.hand);
        WRIST[1].set(FRAME.offHand);
        Quaternionf hand = null;
        if (rig != null && FRAME.visible) {
            rig.pose(FRAME.pinOut, FRAME.spoon);
            float mpu = item.def().metresPerUnit();
            Vector3f grip = rig.palette[rig.grip].getTranslation(new Vector3f());
            Quaternionf gripRot = rig.palette[rig.grip].getUnnormalizedRotation(new Quaternionf()).normalize();
            // Grip +Y (forearm -> fist) along shoulder -> fist, then the pose's own pitch.
            Vector3f along = new Vector3f(FRAME.hand).sub(SHOULDER[0]).normalize();
            TURN.rotationTo(gripRot.transform(new Vector3f(0, 1, 0)), along).premul(
                    new Quaternionf().rotationX(FRAME.pitch));
            M.set(VIEW).translate(FRAME.hand).rotate(TURN).scale(mpu).translate(-grip.x, -grip.y, -grip.z);
            DirectRenderer.submit(rig.model, rig.palette, rig.morphs, M, light, OverlayTexture.NO_OVERLAY,
                    0xFFFFFFFF, DirectPass.HAND, VariantUv.NONE, Paint.NONE, 0, null);
            hand = HAND.set(TURN).mul(gripRot);
            if (FRAME.onPin > 0) {
                Vector3f pin = rig.palette[rig.pin].getTranslation(new Vector3f()).sub(grip).mul(mpu);
                TURN.transform(pin).add(FRAME.hand);
                WRIST[1].lerp(pin, FRAME.onPin);
            }
        }
        for (int side = 0; side < 2; side++) {
            ArmViewPose.solve(WRIST[side], side == 0 ? hand : null, SHOULDER[side],
                    side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE, arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER);
        }
        arms.submit(VIEW, light, p.getSkin(), p.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE),
                p.isModelPartShown(PlayerModelPart.LEFT_SLEEVE));
    }
}
