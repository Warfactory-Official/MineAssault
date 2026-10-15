package com.wf.mineassault.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import com.norwood.ahf.client.body.AhfBody;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.kosmx.playerAnim.impl.animation.AnimationApplier;
import net.minecraft.client.Minecraft;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.anim.constraint.HandConstraints;
import com.wf.mineassault.client.MineAssaultClient;
import com.wf.mineassault.client.item.PackItemAppearance;
import com.wf.mineassault.client.third.ThirdPersonAnim;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Applies semantic grip targets to third-person player arms without per-axis scaling. Render-thread only: one
 * {@link State} reused per {@code prepare -> hide -> render -> restore} of a single model draw.
 */
public final class ThirdPersonArmAdapter {
    @Nullable private static Player lastContactPlayer;
    @Nullable private static Vec3 lastRightHandWorld;
    /** Grip-vs-rest choice shared with first person ({@link HandConstraints}); per gun def. */
    private static final Map<GunDef, HandConstraints[]> HANDS = new IdentityHashMap<>();
    private static final ArmIk[] IK = {new ArmIk(), new ArmIk()};
    private static final PoseStack ARM_POSE = new PoseStack();
    private static final PoseStack ITEM_POSE = new PoseStack();
    private static final Matrix4f ENTITY_INVERSE = new Matrix4f();
    private static final Matrix4f ITEM_TO_ENTITY = new Matrix4f();
    private static final Matrix4f ARM_FRAME = new Matrix4f();
    private static final Matrix4f GRIP = new Matrix4f();
    private static final Vector3f SHOULDER = new Vector3f();
    private static final Vector3f ELBOW = new Vector3f();
    private static final Vector3f REST_HAND = new Vector3f();
    private static final Vector3f TARGET = new Vector3f();
    private static final Vector3f POLE = new Vector3f();
    private static final Vector3f WRIST = new Vector3f();
    private static final Vector3f BLENDED = new Vector3f();
    private static final State STATE = new State();
    /** Wearer whose body draw used {@link #STATE}; its armour layer re-applies it. */
    @Nullable private static LivingEntity armed;
    private static final Map<ModelPart, Segments> SEGMENTS = new WeakHashMap<>();

    private ThirdPersonArmAdapter() { }

    public static void clear() {
        HANDS.clear();
    }

    /** Null means the held model has no canonical right grip, so the authored body pose remains in charge. */
    @Nullable
    public static State prepare(Player player, PlayerModel<?> model, Matrix4fc entityPose) {
        lastContactPlayer = player;
        lastRightHandWorld = null;
        if (player.isInvisible() || ThirdPersonAnim.drawing() != player) return null;
        ItemStack stack = player.getMainHandItem();
        HumanoidArm heldArm = player.getMainArm();
        if (!(stack.getItem() instanceof GunItem)) {
            stack = player.getOffhandItem();
            heldArm = heldArm.getOpposite();
            if (!(stack.getItem() instanceof GunItem)) return null;
        }
        GunDef definition = ((GunItem) stack.getItem()).def();
        SemanticRig rig = MineAssault.content().semanticRigs().get(definition.id());
        if (rig == null || !rig.has(RigRole.GRIP_RIGHT)) return null;

        PackItemAppearance appearance = MineAssaultClient.appearance(stack.getItem());
        if (appearance == null) return null;
        ItemDisplayContext context = heldArm == HumanoidArm.LEFT
                ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
        if (appearance.idleFrame(stack, context, RigRole.GRIP_RIGHT, GRIP) == null) return null;
        ITEM_POSE.setIdentity();
        ITEM_POSE.last().pose().set(entityPose);
        if (model.young) {
            ITEM_POSE.translate(0, 0.75F, 0);
            ITEM_POSE.scale(0.5F, 0.5F, 0.5F);
        }
        model.translateToHand(heldArm, ITEM_POSE);
        ITEM_POSE.mulPose(Axis.XP.rotationDegrees(-90));
        ITEM_POSE.mulPose(Axis.YP.rotationDegrees(180));
        boolean leftContext = context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        ITEM_POSE.translate((leftContext ? -1 : 1) / 16F, 0.125F, -0.625F);
        paItem(player, heldArm, ITEM_POSE);
        // Keep weapon pose resolution in MineAssault's item-space transform, not Minecraft's baked-model path.
        appearance.transformHeldPose(context, ITEM_POSE);
        ENTITY_INVERSE.set(entityPose).invertAffine();
        ITEM_TO_ENTITY.set(ENTITY_INVERSE).mul(ITEM_POSE.last().pose());

        HandConstraints[] hands = HANDS.computeIfAbsent(definition, d -> new HandConstraints[]{
                HandConstraints.build(d.id().toString(), rig, null, false),
                HandConstraints.build(d.id().toString(), rig, null, true)});
        boolean leftMain = heldArm == HumanoidArm.LEFT;
        float ik = ThirdPersonAnim.armIkWeight(player);
        ITEM_TO_ENTITY.transformPosition(GRIP.getTranslation(TARGET));
        if (!part(STATE.main, model, heldArm, TARGET, ik, leftMain)) return null;
        if (heldArm == HumanoidArm.RIGHT && RenderSystem.getVertexSorting() != VertexSorting.ORTHOGRAPHIC_Z) {
            STATE.main.lower.transformPosition(0, (STATE.main.skin.wristY() - STATE.main.skin.elbowY()) / 16F,
                    0, WRIST);
            entityPose.transformPosition(WRIST);
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            lastRightHandWorld = camera.add(WRIST.x, WRIST.y, WRIST.z);
        }
        // Missing support grip (rest baseline) => the authored body pose keeps that arm, as in HandConstraints.
        STATE.supportActive = hands[1].baselineIsGrip()
                && appearance.idleFrame(stack, context, RigRole.GRIP_LEFT, GRIP) != null;
        if (STATE.supportActive) {
            HumanoidArm supportSide = heldArm.getOpposite();
            ITEM_TO_ENTITY.transformPosition(GRIP.getTranslation(TARGET));
                STATE.supportActive = part(STATE.support, model, supportSide, TARGET, ik,
                    supportSide == HumanoidArm.LEFT);
            if (STATE.supportActive) followSolvedArm(STATE.support);
        }
        // TODO(stage 7): weight operation-specific MAGAZINE.GRAB / control-contact targets onto these hand chains.
        return STATE;
    }

    /** PlayerAnimator {@code rightItem} / {@code leftItem} on the held item, as its {@code HeldItemMixin}. */
    private static void paItem(Player player, HumanoidArm arm, PoseStack pose) {
        AnimationApplier anim = ((IAnimatedPlayer) player).playerAnimator_getAnimation();
        if (!anim.isActive()) return;
        String part = arm == HumanoidArm.LEFT ? "leftItem" : "rightItem";
        Vec3f scale = anim.get3DTransform(part, TransformType.SCALE, new Vec3f(1, 1, 1));
        Vec3f rot = anim.get3DTransform(part, TransformType.ROTATION, Vec3f.ZERO);
        Vec3f pos = anim.get3DTransform(part, TransformType.POSITION, Vec3f.ZERO).scale(1 / 16F);
        pose.scale(scale.getX(), scale.getY(), scale.getZ());
        pose.translate(pos.getX(), pos.getY(), pos.getZ());
        pose.mulPose(Axis.ZP.rotation(rot.getZ()));
        pose.mulPose(Axis.YP.rotation(rot.getY()));
        pose.mulPose(Axis.XP.rotation(rot.getX()));
    }

    public static void drawing(@Nullable LivingEntity wearer) {
        armed = wearer;
    }

    /** Armour layer start: solved arms back on for {@code wearer}'s pieces => armour limbs = skin limbs. */
    public static void armour(LivingEntity wearer) {
        if (armed == wearer) STATE.apply();
    }

    @Nullable
    public static Vec3 solvedRightHandWorld(Player player) {
        return lastContactPlayer == player ? lastRightHandWorld : null;
    }

    public static void clearContact(Player player) {
        if (lastContactPlayer == player) {
            lastContactPlayer = null;
            lastRightHandWorld = null;
        }
    }

    /** {@code weight} 0 => authored arm (target = its own hand), 1 => grip. */
    private static boolean part(PartState state, PlayerModel<?> model, HumanoidArm side, Vector3fc target,
                                float weight, boolean left) {
        ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        if (!arm.visible || arm.skipDraw) return false;
        state.side = side;
        state.arm = arm;
        state.skin = SEGMENTS.computeIfAbsent(arm, Segments::of);
        solve(arm, state.skin, left, target, weight, state.upper, state.lower);
        return true;
    }

    /**
     * Vanilla one-piece arm turned to point shoulder -> solved wrist, so layers copying its pose (armour sleeve, off-hand
     * item) follow the drawn arm. Support arm only: the main arm carries the gun's own item transform.
     */
    private static void followSolvedArm(PartState state) {
        state.lower.transformPosition(0, (state.skin.wristY() - state.skin.elbowY()) / 16F, 0, WRIST);
        WRIST.sub(state.arm.x / 16F, state.arm.y / 16F, state.arm.z / 16F);
        if (WRIST.lengthSquared() < 1e-10F) return;
        WRIST.normalize();
        // ModelPart rotation = Rz Ry Rx; with yRot 0, +Y (down the arm) -> (-sin z cos x, cos z cos x, sin x).
        state.arm.xRot = (float) Math.asin(Math.clamp(WRIST.z, -1, 1));
        state.arm.yRot = 0;
        state.arm.zRot = (float) Math.atan2(-WRIST.x, WRIST.y);
    }

    static void solve(ModelPart arm, Segments segments, boolean left, Vector3fc target, float weight,
                      Matrix4f upper, Matrix4f lower) {
        ARM_POSE.setIdentity();
        arm.translateAndRotate(ARM_POSE);
        ARM_FRAME.set(ARM_POSE.last().pose());
        ARM_FRAME.transformPosition(segments.centerX() / 16F, segments.shoulderY() / 16F,
                segments.centerZ() / 16F, SHOULDER);
        ARM_FRAME.transformPosition(segments.centerX() / 16F, segments.elbowY() / 16F,
                segments.centerZ() / 16F, ELBOW);
        ARM_FRAME.transformPosition(segments.centerX() / 16F, segments.wristY() / 16F,
                segments.centerZ() / 16F, REST_HAND);
        upper.set(ARM_FRAME).setTranslation(SHOULDER);
        lower.set(ARM_FRAME).setTranslation(ELBOW);
        // Model space: +Y down, -Z forward, right arm at -X => elbows down and outward.
        POLE.set(left ? 0.6F : -0.6F, 1, -0.3F);
        BLENDED.set(REST_HAND).lerp(target, weight);
        IK[left ? 1 : 0].solve(upper, lower, REST_HAND, BLENDED, SHOULDER, POLE);
    }

    /** Arm cube landmarks, part px: shoulder top, elbow = cube centre (AHF body joint), wrist = fist end. */
    record Segments(float centerX, float centerZ, float shoulderY, float elbowY, float wristY) {
        static Segments of(ModelPart arm) {
            ModelPart.Cube c = arm.getRandomCube(net.minecraft.util.RandomSource.create(0));
            return new Segments((c.minX + c.maxX) * 0.5F, (c.minZ + c.maxZ) * 0.5F, c.minY, (c.minY + c.maxY) * 0.5F,
                    c.maxY);
        }
    }

    public static final class State {
        private final PartState main = new PartState();
        private final PartState support = new PartState();
        private boolean supportActive;

        private State() { }

        /** Solved arms -> AHF body overrides for the next model draw; {@link AhfBody#clear} after it. */
        public void apply() {
            main.apply();
            if (supportActive) support.apply();
        }
    }

    private static final class PartState {
        HumanoidArm side;
        ModelPart arm;
        Segments skin;
        final Matrix4f upper = new Matrix4f();
        final Matrix4f lower = new Matrix4f();
        private final Matrix4f upperPart = new Matrix4f();
        private final Matrix4f lowerPart = new Matrix4f();

        /** Joint frames (origin at shoulder top / elbow) -> arm part space (pivot origin). */
        void apply() {
            upperPart.set(upper).translate(-skin.centerX() / 16F, -skin.shoulderY() / 16F, -skin.centerZ() / 16F);
            lowerPart.set(lower).translate(-skin.centerX() / 16F, -skin.elbowY() / 16F, -skin.centerZ() / 16F);
            AhfBody.overrideArm(side, upperPart, lowerPart);
        }
    }
}
