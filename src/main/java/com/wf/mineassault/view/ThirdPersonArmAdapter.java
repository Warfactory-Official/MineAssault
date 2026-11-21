package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import com.norwood.ahf.client.body.AhfBody;
import com.norwood.ahf.rig.ArmSolver;
import com.norwood.ahf.stance.AhfStance;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Pair;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.kosmx.playerAnim.impl.animation.AnimationApplier;
import net.minecraft.client.Minecraft;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.anim.HandConstraints;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.gun.GunItem;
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
import net.minecraft.util.RandomSource;

/**
 * Applies semantic grip targets to third-person player arms without per-axis scaling. Render-thread only: one
 * {@link State} reused per {@code prepare -> hide -> render -> restore} of a single model draw.
 */
public final class ThirdPersonArmAdapter {
    @Nullable private static Player lastContactPlayer;
    @Nullable private static Vec3 lastRightHandWorld;
    /** Grip-vs-rest choice shared with first person ({@link HandConstraints}); per gun def. */
    private static final Map<GunDef, HandConstraints[]> HANDS = new IdentityHashMap<>();
    private static final ArmSolver[] IK = {new ArmSolver(), new ArmSolver()};
    private static final PoseStack ITEM_POSE = new PoseStack();
    private static final Matrix4f ENTITY_INVERSE = new Matrix4f();
    private static final Matrix4f ITEM_TO_ENTITY = new Matrix4f();
    private static final Matrix4f GRIP = new Matrix4f();
    private static final Vector3f TARGET = new Vector3f();
    private static final Vector3f WRIST = new Vector3f();
    private static final float[] BEND = new float[2];
    private static final State STATE = new State();
    /** Wearer whose body draw used {@link #STATE}; its armour layer re-applies it. */
    @Nullable private static LivingEntity armed;
    private static final Map<ModelPart, ArmSolver.Landmarks> SEGMENTS = new WeakHashMap<>();

    private ThirdPersonArmAdapter() { }

    public static void clear() {
        HANDS.clear();
    }

    /** Null means the held model has no canonical right grip, so the authored body pose remains in charge. */
    @Nullable
    public static State prepare(Player player, PlayerModel<?> model, Matrix4fc entityPose) {
        lastContactPlayer = player;
        lastRightHandWorld = null;
        ThirdPersonGuns.unpose();
        // Weapons blocked (DOWNED) / climbing: the stance clip owns the arms.
        if (player.isInvisible() || ThirdPersonAnim.drawing() != player || AhfStance.weaponsBlocked(player)
                || AhfStance.climb(player, 1.0F) > 0.0F) return null;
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

        PackItemAppearance appearance = ItemExtensions.appearance(stack.getItem());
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
        // Posed family motion (reload, inspect, ...): hands on its contacts; else the idle grips.
        boolean posed = ThirdPersonGuns.pose(player, stack, (GunItem) stack.getItem(),
                Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        Vector3fc mainHand = posed ? ThirdPersonGuns.hand(0) : null;
        if (mainHand != null) {
            TARGET.set(mainHand);
        } else {
            GRIP.getTranslation(TARGET);
        }
        ITEM_TO_ENTITY.transformPosition(TARGET);
        if (!part(STATE.main, model, heldArm, TARGET, leftMain)) return null;
        if (heldArm == HumanoidArm.RIGHT && RenderSystem.getVertexSorting() != VertexSorting.ORTHOGRAPHIC_Z) {
            STATE.main.lower.transformPosition(0, (STATE.main.skin.wristY() - STATE.main.skin.elbowY()) / 16F,
                    0, WRIST);
            entityPose.transformPosition(WRIST);
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            lastRightHandWorld = camera.add(WRIST.x, WRIST.y, WRIST.z);
        }
        // Missing support grip (rest baseline) => the authored body pose keeps that arm, as in HandConstraints.
        Vector3fc supportHand = posed ? ThirdPersonGuns.hand(1) : null;
        if (supportHand != null) {
            TARGET.set(supportHand);
            STATE.supportActive = true;
        } else {
            STATE.supportActive = hands[1].baselineIsGrip()
                    && appearance.idleFrame(stack, context, RigRole.GRIP_LEFT, GRIP) != null;
            GRIP.getTranslation(TARGET);
        }
        if (STATE.supportActive) {
            HumanoidArm supportSide = heldArm.getOpposite();
            ITEM_TO_ENTITY.transformPosition(TARGET);
            STATE.supportActive = part(STATE.support, model, supportSide, TARGET, supportSide == HumanoidArm.LEFT);
            if (STATE.supportActive) followSolvedArm(STATE.support);
        }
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

    /** The parts {@link #rigidArmsBegin} rewrote and their authored poses, put back by {@link #rigidArmsEnd}. */
    private static final ModelPart[] REWRITTEN = new ModelPart[4];
    private static final net.minecraft.client.model.geom.PartPose[] AUTHORED = new net.minecraft.client.model.geom.PartPose[4];
    private static final Vector3f EULER = new Vector3f();

    /**
     * Start of a layer that hangs rigid pieces off the model parts (Golem Core's humanoid layers: NTM: Continuum's armour). AHF draws the body bent: the
     * head and the arms ride the bent upper torso and the solved arms bend at the elbow, none of which is on the parts. The parts are set to what AHF drew
     * for the layer: the head and the upper arms (solved or not) to their frames, the body halfway through the bend; AHF's frames are left holding the
     * drawn arms, forearms too, for a layer that bends its sleeves. Without AHF's body the solved arms point shoulder -> solved wrist.
     * {@link #rigidArmsEnd} puts the authored poses back (the held item and later layers hang off them).
     */
    public static void rigidArmsBegin(LivingEntity wearer, Object parentModel) {
        if (REWRITTEN[0] != null || !(parentModel instanceof PlayerModel<?> model)) return;
        com.norwood.ahf.body.BodyMesh mesh = com.norwood.ahf.client.body.BodyRenderer.mesh(model);
        boolean solved = armed == wearer && STATE.main.arm != null;
        if (mesh == null && !solved) return;
        ModelPart[] parts = {model.head, model.body, model.rightArm, model.leftArm};
        for (int i = 0; i < 4; i++) {
            REWRITTEN[i] = parts[i];
            AUTHORED[i] = parts[i].storePose();
        }
        if (mesh != null) {
            // AHF's frames as drawn, the solved arms in them: a layer that bends its sleeves (Continuum's, through the bridge) reads the forearms there
            if (solved) {
                STATE.apply();
                overridden = true;
            }
            com.norwood.ahf.client.body.BodyRenderer.pose(model, model, mesh);
            set(model.head, com.norwood.ahf.client.body.BodyRenderer.frame(com.norwood.ahf.body.BodyMesh.Joint.HEAD));
            // the body stays on its bone: a layer that cuts its chest at the waist bends the chest itself (Continuum's, through the bridge)
            set(model.rightArm, com.norwood.ahf.client.body.BodyRenderer.frame(com.norwood.ahf.body.BodyMesh.Joint.RIGHT_ARM));
            set(model.leftArm, com.norwood.ahf.client.body.BodyRenderer.frame(com.norwood.ahf.body.BodyMesh.Joint.LEFT_ARM));
        }
        if (solved && mesh == null) {
            // without AHF's frames the solved arms are drawn from their authored shoulders (the overrides are model space): back to those, then along the solve
            restore(STATE.main.arm);
            followSolvedArm(STATE.main);
            if (STATE.supportActive) {
                restore(STATE.support.arm);
                followSolvedArm(STATE.support);
            }
        }
    }

    private static boolean overridden;

    public static void rigidArmsEnd() {
        if (overridden) {
            AhfBody.clear();
            overridden = false;
        }
        for (int i = 0; i < 4; i++) {
            if (REWRITTEN[i] != null) REWRITTEN[i].loadPose(AUTHORED[i]);
            REWRITTEN[i] = null;
        }
    }

    private static void restore(ModelPart part) {
        for (int i = 0; i < 4; i++) if (REWRITTEN[i] == part) part.loadPose(AUTHORED[i]);
    }

    /** A part posed by a model-space frame: {@code ModelPart} is translate(x/16, y/16, z/16) then rotate Z * Y * X. */
    private static void set(ModelPart part, Matrix4fc frame) {
        part.x = frame.m30() * 16F;
        part.y = frame.m31() * 16F;
        part.z = frame.m32() * 16F;
        frame.getEulerAnglesZYX(EULER);
        part.xRot = EULER.x;
        part.yRot = EULER.y;
        part.zRot = EULER.z;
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

    private static boolean part(PartState state, PlayerModel<?> model, HumanoidArm side, Vector3fc target,
                                boolean left) {
        ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        if (!arm.visible || arm.skipDraw) return false;
        state.side = side;
        state.arm = arm;
        state.skin = SEGMENTS.computeIfAbsent(arm, ThirdPersonArmAdapter::landmarks);
        bend(left ? "leftArm" : "rightArm", BEND);
        IK[left ? 1 : 0].solve(arm.x, arm.y, arm.z, arm.xRot, arm.yRot, arm.zRot, state.skin, left, target, BEND[0],
                BEND[1], state.upper, state.lower);
        return true;
    }

    /** PlayerAnimator bend {@code (axis, angle)} of {@code part} on the player being drawn; none => 0. */
    private static void bend(String part, float[] out) {
        out[0] = 0;
        out[1] = 0;
        if (!(ThirdPersonAnim.drawing() instanceof IAnimatedPlayer p)) return;
        AnimationApplier anim = p.playerAnimator_getAnimation();
        if (!anim.isActive()) return;
        Pair<Float, Float> b = anim.getBend(part);
        out[0] = b.getLeft();
        out[1] = b.getRight();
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

    /** Arm cube landmarks of the drawn model part (skin mods may differ from vanilla's). */
    private static ArmSolver.Landmarks landmarks(ModelPart arm) {
        ModelPart.Cube c = arm.getRandomCube(RandomSource.create(0));
        return new ArmSolver.Landmarks((c.minX + c.maxX) * 0.5F, (c.minZ + c.maxZ) * 0.5F, c.minY,
                (c.minY + c.maxY) * 0.5F, c.maxY);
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
        ArmSolver.Landmarks skin;
        final Matrix4f upper = new Matrix4f();
        final Matrix4f lower = new Matrix4f();
        private final Matrix4f upperPart = new Matrix4f();
        private final Matrix4f lowerPart = new Matrix4f();

        void apply() {
            ArmSolver.partFrames(skin, upper, lower, upperPart, lowerPart);
            AhfBody.overrideArm(side, upperPart, lowerPart);
        }
    }
}
