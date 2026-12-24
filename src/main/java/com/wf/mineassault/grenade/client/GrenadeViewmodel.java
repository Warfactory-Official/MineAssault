package com.wf.mineassault.grenade.client;

import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.mineassault.pack.Hinge;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.mineassault.view.GunModels;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import com.wf.wflib.platform.event.RenderPasses;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * First-person grenade: model at the right fist ({@code grip_right} = fist end), pose from {@link GrenadePose}; left
 * fist blended onto {@code pin} by {@link GrenadePose.Frame#onPin}. Pulled pin follows the left fist; spoon swung by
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
    /** View space already faces the camera. */
    private static final Quaternionf FACING = new Quaternionf();
    /** Off fist relative to the ring it pinches: beside it, or the fist hides ring and grenade. View space. */
    /** Off fist relative to the wick's foot while lighting, and the lighter's case relative to that fist. */
    private static final Vector3f UNDER_WICK = new Vector3f(-0.046F, -0.105F, 0);
    private static final Vector3f IN_FIST = new Vector3f(0.006F, 0.045F, 0.032F);
    private static final Vector3f PINCH = new Vector3f(-0.048F, -0.018F, 0);
    /** Grenade past the fist end along the forearm, metres: centred on it, the fist block hides the body. */
    private static final float HELD_OUT = 0.045F;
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
        final Vector3f pinRest;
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
            pinRest = semantic.require(RigRole.PIN).localTransform().getTranslation(new Vector3f());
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

        /** @param pinMoved model units off the pin's rest, null = seated */
        void pose(boolean pinGone, @Nullable Vector3f pinMoved, float spoonT) {
            table.resetToRest(scratch);
            if (pinGone) {
                table.setScale(scratch, pin, 0, 0, 0);
            } else if (pinMoved != null) {
                table.setTranslation(scratch, pin, pinRest.x + pinMoved.x, pinRest.y + pinMoved.y,
                        pinRest.z + pinMoved.z);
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
        PlayerArms arms = PlayerArms.get();
        Rig rig = rig(item.def());
        if (arms == null) {
            return;
        }
        VIEW.set(e.getPoseStack().last().pose());
        ViewmodelRenderer.counterVanilla(p, pt, VIEW);
        int light = e.getPackedLight();
        ArmViewPose.shoulder(false, SHOULDER[0]);
        ArmViewPose.shoulder(true, SHOULDER[1]);
        WRIST[0].set(FRAME.hand);
        WRIST[1].set(FRAME.offHand);
        Quaternionf hand = null;
        if (rig != null && FRAME.visible) {
            boolean lit = LocalGrenade.lit(p);
            rig.pose(FRAME.ringGone && !lit, null, FRAME.spoon);
            float mpu = item.def().metresPerUnit();
            Vector3f grip = rig.palette[rig.grip].getTranslation(new Vector3f());
            Quaternionf gripRot = rig.palette[rig.grip].getUnnormalizedRotation(new Quaternionf()).normalize();
            // Grip +Y (forearm -> fist) along shoulder -> fist, then the pose's own pitch.
            Vector3f along = new Vector3f(FRAME.hand).sub(SHOULDER[0]).normalize();
            TURN.rotationTo(gripRot.transform(new Vector3f(0, 1, 0)), along).premul(
                    new Quaternionf().rotationX(FRAME.pitch));
            Vector3f held = new Vector3f(along).mul(HELD_OUT).add(FRAME.hand);
            M.set(VIEW).translate(held).rotate(TURN).scale(mpu).translate(-grip.x, -grip.y, -grip.z);
            Vector3f pin = rig.palette[rig.pin].getTranslation(new Vector3f()).sub(grip).mul(mpu);
            TURN.transform(pin).add(held);
            WRIST[1].lerp(new Vector3f(pin).add(LocalGrenade.lit(p) ? UNDER_WICK : PINCH), FRAME.onPin);
            // a wick stays on the grenade: the off hand brings the lighter under it
            float struck = LocalGrenade.lighting + pt;
            if (lit && LocalGrenade.mode != LocalGrenade.Mode.IDLE && struck < Lighter.GONE) {
                Lighter.draw(VIEW, new Vector3f(WRIST[1]).add(IN_FIST), struck, light, RenderPasses.buffers(e));
            }
            if (lit && (LocalGrenade.mode == LocalGrenade.Mode.HOLD || LocalGrenade.mode == LocalGrenade.Mode.COOKING)
                    && WickFx.ready()) {
                // low on the wick: its tip leaves the frame when the stick is wound back
                Vector3f tip = TURN.transform(new Vector3f(0, 0.022F, 0)).add(pin);
                WickFx.burning(RenderPasses.buffers(e), VIEW, tip, FACING,
                        new Vector3f(0, 1, 0), 0.022F, (p.tickCount + pt) / 20F, 0.6F);
            }
            if (FRAME.ringHeld && !lit) {
                Vector3f moved = new Vector3f(WRIST[1]).sub(PINCH).sub(pin);
                TURN.transformInverse(moved).div(mpu);
                rig.pose(false, moved, FRAME.spoon);
            }
            DirectRenderer.submitPalette(rig.model, rig.palette, rig.morphs, M, light, OverlayTexture.NO_OVERLAY,
                    0xFFFFFFFF, DirectPass.HAND, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
            hand = HAND.set(TURN).mul(gripRot);
        }
        for (int side = 0; side < 2; side++) {
            // through the release the wrist would be forced past what the arm skin can twist to
            Quaternionf sideHand = side == 0 && LocalGrenade.toss < 0 ? hand : null;
            float twist = ArmViewPose.solve(WRIST[side], sideHand, SHOULDER[side],
                    side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE, arms.lengths, UPPER, LOWER, ELBOW);
            arms.pose(side, UPPER, LOWER, twist, ArmViewPose.swing(sideHand, LOWER), ArmLimits.DEFAULT.twist());
        }
        arms.submit(VIEW, light, 0xFFFFFFFF, p);
    }
}
