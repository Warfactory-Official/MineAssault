package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import com.norwood.ahf.client.body.AhfBody;
import com.norwood.ahf.client.body.BodyRenderer;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.norwood.ahf.hook.AhfHooks;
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
import org.joml.Quaternionf;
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
    private static final Vector3f WRIST = new Vector3f(), WORK_GRIP = new Vector3f(),
            LEFT_GRIP = new Vector3f();
    /** Last {@link #prepare}, per arm (0 right, 1 left): hand goal, gun model units; drawn wrist, camera-relative. */
    private static final Vector3f[] CONTACT_GOAL = {new Vector3f(), new Vector3f()},
            CONTACT_WRIST = {new Vector3f(), new Vector3f()};
    /** Per arm: 0 none (no grip), 1 solved onto the goal, 2 authored arm kept beside a grip. */
    private static final int[] CONTACT = new int[2];
    private static final PoseStack AUTHORED = new PoseStack();
    private static final float[] BEND = new float[2];
    private static final State STATE = new State();
    /** Wearer whose body draw used {@link #STATE}; its armour layer re-applies it. */
    @Nullable private static LivingEntity armed;
    private static final Map<ModelPart, ArmSolver.Landmarks> SEGMENTS = new WeakHashMap<>();

    private ThirdPersonArmAdapter() { }

    public static void clear() {
        HANDS.clear();
        LINES.clear();
    }

    /** Null means the held model has no canonical right grip, so the authored body pose remains in charge. */
    @Nullable
    public static State prepare(Player player, PlayerModel<?> model, Matrix4fc entityPose) {
        lastContactPlayer = player;
        lastRightHandWorld = null;
        CONTACT[0] = CONTACT[1] = 0;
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
        ITEM_FRAME.set(ITEM_POSE.last().pose());
        paItem(player, heldArm, ITEM_POSE);
        // Keep weapon pose resolution in MineAssault's item-space transform, not Minecraft's baked-model path.
        appearance.transformHeldPose(context, ITEM_POSE);
        ENTITY_INVERSE.set(entityPose).invertAffine();
        ITEM_TO_ENTITY.set(ENTITY_INVERSE).mul(ITEM_POSE.last().pose());

        HandConstraints[] hands = HANDS.computeIfAbsent(definition, d -> new HandConstraints[]{
                HandConstraints.build(d.id().toString(), rig, null, false),
                HandConstraints.build(d.id().toString(), rig, null, true)});
        // Posed family motion (reload, inspect, ...): hands on its contacts; else the idle grips.
        boolean posed = ThirdPersonGuns.pose(player, stack, (GunItem) stack.getItem(),
                Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        // Left shoulder (`_mirror` clips): the left arm takes the grip_right hand (motions too: draw, bolt, reload),
        // the right (item) arm the support.
        HumanoidArm mainSide = ThirdPersonAnim.leftShoulder() ? heldArm.getOpposite() : heldArm;
        HumanoidArm supportSide = mainSide.getOpposite();
        boolean leftMain = mainSide == HumanoidArm.LEFT;
        int supportArm = leftMain ? 0 : 1;
        Vector3fc mainHand = posed ? ThirdPersonGuns.hand(0) : null;
        // Left shoulder, gun unreflected: right arm works the right-side bolt / charging handle, left holds the grip;
        // left arm works a left-side one, right holds the handguard
        boolean work = mainHand != null && ThirdPersonAnim.leftShoulder();
        float hold = work ? ThirdPersonGuns.rightWork(WORK_GRIP, true) : 0;
        float rightWork = work ? ThirdPersonGuns.rightWork(WORK_GRIP, false) : 0;
        Vector3fc supportHand = posed ? ThirdPersonGuns.hand(1) : null;
        float leftWork = work && supportHand != null ? ThirdPersonGuns.leftWork(LEFT_GRIP, false) : 0;
        float leftHold = work && supportHand != null ? ThirdPersonGuns.leftWork(LEFT_GRIP, true) : 0;
        if (mainHand != null) {
            MAIN_GOAL.set(mainHand).lerp(WORK_GRIP, hold);
            if (leftWork > 0) MAIN_GOAL.lerp(supportHand, leftWork);
        } else {
            GRIP.getTranslation(MAIN_GOAL);
        }
        CONTACT_GOAL[leftMain ? 1 : 0].set(MAIN_GOAL);
        ITEM_TO_ENTITY.transformPosition(MAIN_GOAL);
        // Missing support grip (rest baseline) => the authored body pose keeps that arm, as in HandConstraints.
        boolean supportGoal = supportHand != null;
        if (supportGoal) {
            SUPPORT_GOAL.set(supportHand).lerp(LEFT_GRIP, leftHold);
            STATE.supportActive = true;
        } else {
            supportGoal = appearance.idleFrame(stack, context, RigRole.GRIP_LEFT, GRIP) != null;
            STATE.supportActive = hands[1].baselineIsGrip() && supportGoal;
            GRIP.getTranslation(SUPPORT_GOAL);
        }
        if (rightWork > 0) {
            SUPPORT_GOAL.lerp(mainHand, STATE.supportActive ? rightWork : 1);
            STATE.supportActive = true;
        }
        if (supportGoal || STATE.supportActive) CONTACT_GOAL[supportArm].set(SUPPORT_GOAL);
        ITEM_TO_ENTITY.transformPosition(SUPPORT_GOAL);
        seat(player, model, stack, definition, appearance, context, rig, mainSide, posed && ThirdPersonGuns.acting(),
                entityPose, STATE.supportActive);
        if (!part(STATE.main, model, mainSide, MAIN_GOAL, leftMain)) return null;
        contact(STATE.main, entityPose);
        if (mainSide == HumanoidArm.RIGHT && RenderSystem.getVertexSorting() != VertexSorting.ORTHOGRAPHIC_Z) {
            STATE.main.lower.transformPosition(0, (STATE.main.skin.wristY() - STATE.main.skin.elbowY()) / 16F,
                    0, WRIST);
            entityPose.transformPosition(WRIST);
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            lastRightHandWorld = camera.add(WRIST.x, WRIST.y, WRIST.z);
        }
        if (STATE.supportActive) {
            STATE.supportActive = part(STATE.support, model, supportSide, SUPPORT_GOAL,
                    supportSide == HumanoidArm.LEFT);
            if (STATE.supportActive) contact(STATE.support, entityPose);
            // The item arm carries the gun transform: turning it would move the gun.
            if (STATE.supportActive && supportSide != heldArm) followSolvedArm(STATE.support);
        }
        if (!STATE.supportActive && supportGoal) authored(model, supportSide, entityPose);
        return STATE;
    }

    private static void contact(PartState state, Matrix4fc entityPose) {
        int arm = state.side == HumanoidArm.LEFT ? 1 : 0;
        state.lower.transformPosition(0, (state.skin.wristY() - state.skin.elbowY()) / 16F, 0, CONTACT_WRIST[arm]);
        entityPose.transformPosition(CONTACT_WRIST[arm]);
        CONTACT[arm] = 1;
    }

    /** Authored one-piece arm's fist end (vanilla hand px (-+1, 10, 0)), camera-relative. */
    private static void authored(PlayerModel<?> model, HumanoidArm side, Matrix4fc entityPose) {
        int arm = side == HumanoidArm.LEFT ? 1 : 0;
        AUTHORED.setIdentity();
        AUTHORED.last().pose().set(entityPose);
        (arm == 1 ? model.leftArm : model.rightArm).translateAndRotate(AUTHORED);
        AUTHORED.last().pose().transformPosition((arm == 1 ? 1 : -1) / 16F, 10 / 16F, 0, CONTACT_WRIST[arm]);
        CONTACT[arm] = 2;
    }

    /**
     * Harness: {@code arm} (0 right, 1 left) of {@code player}'s last solve; 0 none, 1 solved, 2 authored arm beside
     * a grip. {@code goal} gun model units, {@code wrist} camera-relative.
     */
    public static int contact(Player player, int arm, Vector3f goal, Vector3f wrist) {
        if (lastContactPlayer != player || CONTACT[arm] == 0) return 0;
        goal.set(CONTACT_GOAL[arm]);
        wrist.set(CONTACT_WRIST[arm]);
        return CONTACT[arm];
    }

    /**
     * Shoulder pocket (shoulder pivot + this, torso frame, blocks; inward sign applied per side): chest front (half depth
     * 0.125) + stock half width; == `a3_pose.POCKET`.
     */
    private static final float POCKET_IN = 0.1925F, POCKET_DOWN = 0.06F, POCKET_FWD = -0.145F;
    private static final Quaternionf TORSO = new Quaternionf();
    /** Butt-seating offset limit, blocks. */
    private static final float BUTT_MAX = 0.12F;
    /** Butt settles onto the pocket in this many seconds: hip / ADS (Igblon `ButtSettleSeconds`). */
    private static final float BUTT_SETTLE_S = 0.35F, BUTT_SETTLE_ADS_S = 0.15F;
    private static final Matrix4f ITEM_FRAME = new Matrix4f();
    private static final Matrix4f TO_ITEM_FRAME = new Matrix4f(), FROM_ITEM_FRAME = new Matrix4f(),
            SHOULDER_FRAME = new Matrix4f();
    /** Seat reach bound: share of the arm (shoulder top -> fist) under {@code ArmSolver}'s 0.97 clamp. */
    private static final float REACH = 0.96F;
    private static final int REACH_PASSES = 4;
    /** Hand goals of the current {@link #prepare}, entity frame. */
    private static final Vector3f MAIN_GOAL = new Vector3f(), SUPPORT_GOAL = new Vector3f(), SHOULDER = new Vector3f(),
            STEP = new Vector3f(), OFF_BEFORE = new Vector3f();
    private static final Matrix4f BUTT_FRAME = new Matrix4f();
    private static final Vector3f BUTT = new Vector3f();
    private static final Map<Player, Vector3f> BUTT_OFFSET = new WeakHashMap<>();
    private static final Map<Player, float[]> WELD = new WeakHashMap<>();
    private static final Map<GunDef, Line> LINES = new IdentityHashMap<>();
    /** ADS offset limit, blocks: sight line from chest pocket up to the eye. */
    private static final float WELD_MAX = 0.4F;
    /** Cheek weld head turn, rad. */
    private static final float HEAD_PITCH = (float) Math.toRadians(14), HEAD_ROLL = (float) Math.toRadians(12);
    /** Gun-side eye, head part px: x off the midline, above the neck, ahead of the face. */
    private static final float EYE_X = 2F, EYE_Y = -3.5F, EYE_Z = -4.5F;
    private static final PoseStack HEAD_POSE = new PoseStack();
    private static final Vector3f DELTA = new Vector3f(), AXIS = new Vector3f(), ACROSS = new Vector3f(),
            EYE = new Vector3f(), LINE = new Vector3f();

    /** Held-item position offset (item frame, blocks) seating the gun's {@code butt} in the shoulder pocket; null => none. */
    @Nullable
    public static Vector3fc buttOffset(Player player) {
        return BUTT_OFFSET.get(player);
    }

    /**
     * Soft attractor (first-order lag; offset already in the item frame): hip => {@code butt} onto the shoulder pocket
     * of the grip hand's side; ADS (weight {@link #WELD}) => across the sight line onto the head's eye ({@link #eye}),
     * butt depth kept. Posed motion => offset decays. Stockless hip => clip pose.
     */
    private static void seat(Player player, PlayerModel<?> model, ItemStack stack, GunDef def,
                             PackItemAppearance appearance, ItemDisplayContext context, SemanticRig rig,
                             HumanoidArm side, boolean posed, Matrix4fc entityPose, boolean support) {
        float dt = Minecraft.getInstance().getTimer().getRealtimeDeltaTicks() / 20F;
        float aim = weld(player, posed ? 0 : AhfHooks.gunAimProgress(player), dt);
        boolean stocked = rig.has(RigRole.BUTT) && appearance.idleFrame(stack, context, RigRole.BUTT, BUTT_FRAME) != null;
        Matrix4fc line = aim > 0 ? line(def, stack) : null;
        if (line == null) aim = 0;
        if (aim > 0) tiltHead(model, side, stocked, aim);
        if (!stocked && aim == 0 && !BUTT_OFFSET.containsKey(player)) return;
        Vector3f off = BUTT_OFFSET.computeIfAbsent(player, p -> new Vector3f());
        TO_ITEM_FRAME.set(ITEM_FRAME).invertAffine().mul(entityPose);
        Vector3f delta = DELTA.zero();
        if (posed) {
            delta.set(off).negate();
        } else {
            if (stocked) {
                ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
                BUTT_FRAME.getTranslation(BUTT);
                ITEM_TO_ENTITY.transformPosition(BUTT);
                float in = side == HumanoidArm.RIGHT ? POCKET_IN : -POCKET_IN;
                TORSO.rotationZYX(model.body.zRot, model.body.yRot, model.body.xRot);
                delta.set(in, POCKET_DOWN, POCKET_FWD).rotate(TORSO).add(arm.x / 16F, arm.y / 16F, arm.z / 16F)
                        .sub(BUTT);
            }
            if (aim > 0) {
                ITEM_TO_ENTITY.transformDirection(line.getColumn(2, AXIS)).normalize();
                Vector3f across = eye(model, side, entityPose, EYE).sub(ITEM_TO_ENTITY.transformPosition(
                        line.getTranslation(LINE)));
                across.fma(-across.dot(AXIS), AXIS);
                delta.fma(-delta.dot(AXIS), AXIS, ACROSS);
                delta.add(across.sub(ACROSS).mul(aim));
            }
            TO_ITEM_FRAME.transformDirection(delta);
            if (!stocked) delta.fma(aim - 1, off);
        }
        float seconds = aim > 0 ? BUTT_SETTLE_ADS_S : BUTT_SETTLE_S;
        OFF_BEFORE.set(off);
        off.add(delta.mul(1F - (float) Math.exp(-dt / seconds)));
        float max = BUTT_MAX + (WELD_MAX - BUTT_MAX) * aim;
        if (off.length() > max) off.normalize(max);
        FROM_ITEM_FRAME.set(TO_ITEM_FRAME).invertAffine().transformDirection(STEP.set(off).sub(OFF_BEFORE));
        // Hands on the gun over butt in the pocket and BUTT_MAX (Hecate II pull 0.39 m: grip past the trigger arm's
        // reach; posed motion: clip goals)
        if (!posed) {
            for (int i = 0; i < REACH_PASSES; i++) {
                if (support) reach(model, side.getOpposite(), SUPPORT_GOAL, STEP);
                reach(model, side, MAIN_GOAL, STEP);
            }
            TO_ITEM_FRAME.transformDirection(off.set(STEP)).add(OFF_BEFORE);
        }
        // Goals onto the gun as drawn (offset applied after them)
        MAIN_GOAL.add(STEP);
        SUPPORT_GOAL.add(STEP);
    }

    /** {@code delta} (entity frame) moved so {@code goal + delta} lies within {@code side}'s solve reach. */
    private static void reach(PlayerModel<?> model, HumanoidArm side, Vector3fc goal, Vector3f delta) {
        ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        ArmSolver.Landmarks lm = SEGMENTS.computeIfAbsent(arm, ThirdPersonArmAdapter::landmarks);
        SHOULDER_FRAME.translation(arm.x / 16F, arm.y / 16F, arm.z / 16F).rotateZYX(arm.zRot, arm.yRot, arm.xRot)
                .transformPosition(lm.centerX() / 16F, lm.shoulderY() / 16F, lm.centerZ() / 16F, SHOULDER);
        float r = (lm.wristY() - lm.shoulderY()) / 16F * REACH;
        SHOULDER.negate().add(goal).add(delta);
        float d = SHOULDER.length();
        if (d > r) delta.fma(r / d - 1, SHOULDER);
    }

    /** ADS weight per player, eased over {@link #BUTT_SETTLE_ADS_S}. */
    private static float weld(Player player, float target, float dt) {
        float[] w = WELD.computeIfAbsent(player, p -> new float[1]);
        w[0] += (target - w[0]) * (1F - (float) Math.exp(-dt / BUTT_SETTLE_ADS_S));
        return w[0];
    }

    /** Active sight's eye frame, gun model space (-z = line of sight); null => none. Cached per gun state. */
    @Nullable
    private static Matrix4fc line(GunDef def, ItemStack stack) {
        GunState s = Guns.state(stack);
        Line cached = LINES.get(def);
        if (cached == null || !cached.state.equals(s)) {
            cached = new Line(s, Sights.active(def, s).eyeFrame());
            LINES.put(def, cached);
        }
        return cached.eye;
    }

    private record Line(GunState state, @Nullable Matrix4f eye) {
    }

    /** Cheek weld: head pitched down, rolled toward the gun side (stocked only), by {@code aim}. */
    private static void tiltHead(PlayerModel<?> model, HumanoidArm side, boolean stocked, float aim) {
        model.head.xRot += HEAD_PITCH * aim;
        if (stocked) model.head.zRot += (side == HumanoidArm.RIGHT ? -HEAD_ROLL : HEAD_ROLL) * aim;
        model.hat.copyFrom(model.head);
    }

    /** Gun-side eye just in front of the face, entity frame (waist bend included, as the item's). */
    private static Vector3f eye(PlayerModel<?> model, HumanoidArm side, Matrix4fc entityPose, Vector3f out) {
        HEAD_POSE.setIdentity();
        HEAD_POSE.last().pose().set(entityPose);
        BodyRenderer.handPre(model, ((BodyRenderer.SlimArms) model).ahf$slim(), HEAD_POSE);
        model.head.translateAndRotate(HEAD_POSE);
        HEAD_POSE.last().pose().transformPosition((side == HumanoidArm.RIGHT ? -EYE_X : EYE_X) / 16F, EYE_Y / 16F,
                EYE_Z / 16F, out);
        return ENTITY_INVERSE.transformPosition(out);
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
