package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import com.wf.ahf.client.body.AhfBody;
import com.wf.ahf.client.body.BodyRenderer;
import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.PoseClip;
import com.wf.ahf.rig.ArmSolver;
import com.wf.mineassault.gun.OffHand;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.ArmGoals;
import com.wf.mineassault.anim.GunSeat;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.anim.GunArmOwnership;
import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Applies semantic grip targets to third-person player arms without per-axis scaling. Render-thread only: one
 * {@link State} reused per {@code prepare -> hide -> render -> restore} of a single model draw.
 */
public final class ThirdPersonArmAdapter {
    @Nullable private static Player lastContactPlayer;
    private static final ArmSolver[] IK = {new ArmSolver(), new ArmSolver()};
    private static final PoseStack ITEM_POSE = new PoseStack();
    private static final Matrix4f ENTITY_INVERSE = new Matrix4f();
    private static final Matrix4f ITEM_TO_ENTITY = new Matrix4f();
    private static final Matrix4f GRIP = new Matrix4f();
    private static final Vector3f WRIST = new Vector3f(), MAIN_REST = new Vector3f(), SUPPORT_REST = new Vector3f();
    private static final ArmGoals GOALS = new ArmGoals();
    /** Last {@link #prepare}, per arm (0 right, 1 left): hand goal, gun model units; drawn wrist, camera-relative. */
    private static final Vector3f[] CONTACT_GOAL = {new Vector3f(), new Vector3f()},
            CONTACT_WRIST = {new Vector3f(), new Vector3f()};
    /** Per arm: 0 none (no grip), 1 solved onto the goal, 2 authored arm kept beside a grip. */
    private static final int[] CONTACT = new int[2];
    private static final PoseStack AUTHORED = new PoseStack();
    private static final State STATE = new State();
    /** Wearer whose body draw used {@link #STATE}; its armour layer re-applies it. */
    @Nullable private static LivingEntity armed;
    private static final Map<ModelPart, ArmSolver.Landmarks> SEGMENTS = new WeakHashMap<>();

    private ThirdPersonArmAdapter() { }

    static boolean leftHanded(Player player) {
        return player.getMainArm() == HumanoidArm.LEFT;
    }

    /** Per player: last draw's solved wrist goals, model space; client rig solves its arms to them. */
    private static final Map<Player, Targets> TARGETS = new WeakHashMap<>();

    private static final class Targets {
        final Vector3f right = new Vector3f(), left = new Vector3f();
        int mask;
        long tick;
    }

    public static void clear() {
        LINES.clear();
        TARGETS.clear();
    }

    /**
     * {@link AhfHooks.HandTargets} of client players: the drawn arms' goals (server = {@code ServerGunMotion}).
     * Stale past one tick (not drawn: first person, culled, gun lowered) => no opinion.
     */
    public static int targets(LivingEntity e, AhfHooks.HandFrame frame, long tick, Vector3f right, Vector3f left) {
        Targets t = e instanceof Player p && e.level().isClientSide ? TARGETS.get(p) : null;
        if (t == null || t.mask == 0 || tick - t.tick > 1) {
            return 0;
        }
        right.set(t.right);
        left.set(t.left);
        return t.mask;
    }

    private static void target(Player player, HumanoidArm side, Vector3fc goal) {
        Targets t = TARGETS.computeIfAbsent(player, k -> new Targets());
        (side == HumanoidArm.RIGHT ? t.right : t.left).set(goal);
        t.mask |= 1 << side.ordinal();
    }

    /** Null means the held model has no canonical right grip, so the authored body pose remains in charge. */
    @Nullable
    public static State prepare(Player player, PlayerModel<?> model, Matrix4fc entityPose, boolean drawn,
                                boolean leftShoulder) {
        boolean busy = OffHand.busy(player);
        leftShoulder &= !busy;
        lastContactPlayer = player;
        if (seated == player) seated = null;
        CONTACT[0] = CONTACT[1] = 0;
        Targets last = TARGETS.get(player);
        if (last != null) {
            last.mask = 0;
            last.tick = player.level().getGameTime();
        }
        ThirdPersonGuns.unpose();
        if (!drawn) return null;
        // Screens set the current angles only, not last tick's.
        float pt = onScreen() ? 1 : Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        ItemStack stack = Guns.held(player);
        if (stack == null) return helping(player, model, entityPose, pt);
        HumanoidArm heldArm = stack == player.getMainHandItem() ? player.getMainArm() : player.getMainArm().getOpposite();
        GunDef definition = ((GunItem) stack.getItem()).def();
        SemanticRig rig = MineAssault.content().semanticRigs().get(definition.id());
        if (!GunArmOwnership.drives(player, rig)) return null;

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
        // Keep weapon pose resolution in MineAssault's item-space transform, not Minecraft's baked-model path.
        appearance.transformHeldPose(context, ITEM_POSE);
        ENTITY_INVERSE.set(entityPose).invertAffine();

        // Posed family motion (reload, inspect, ...): hands on its contacts; else the idle grips.
        boolean posed = ThirdPersonGuns.pose(player, stack, (GunItem) stack.getItem(), pt);
        // Left shoulder (`_mirror` clips): the left arm takes the grip_right hand (motions too: draw, bolt, reload),
        // the right (item) arm the support.
        HumanoidArm mainSide = leftShoulder ? heldArm.getOpposite() : heldArm;
        HumanoidArm supportSide = mainSide.getOpposite();
        boolean leftMain = mainSide == HumanoidArm.LEFT;
        int supportArm = leftMain ? 0 : 1;
        GunPoser poser = posed ? ThirdPersonGuns.poser() : null;
        GRIP.getTranslation(MAIN_REST);
        // Missing support grip (rest baseline) => the authored body pose keeps that arm, as in HandGoal.
        boolean supportRest = false;
        if (poser == null || poser.hand(1) == null) {
            supportRest = appearance.idleFrame(stack, context, RigRole.GRIP_LEFT, GRIP) != null;
            GRIP.getTranslation(SUPPORT_REST);
        }
        GOALS.solve(poser, leftShoulder, MAIN_REST, supportRest ? SUPPORT_REST : null,
                rig.has(RigRole.GRIP_LEFT));
        // One-hand grip, idle: support arm off the gun (the item arm carries the gun: kept).
        STATE.supportActive = GOALS.supportActive && !(supportSide != heldArm && !(posed && ThirdPersonGuns.acting())
                && !busy && Guns.state(stack).oneHand() && Recoil.oneHandAllowed(definition));
        float off = ease(OFF, player, busy && !(posed && ThirdPersonGuns.acting()) ? 1 : 0,
                Minecraft.getInstance().getTimer().getRealtimeDeltaTicks() / 20F, OFF_SETTLE_S);
        boolean supportGoal = GOALS.hasSupport;
        seat(player, model, stack, definition, appearance, context, rig, mainSide, posed && ThirdPersonGuns.acting(),
                posed ? ThirdPersonGuns.kick() : 0, entityPose, STATE.supportActive && off < 0.5F, pt,
                ITEM_POSE.last().pose());
        ITEM_TO_ENTITY.set(ENTITY_INVERSE).mul(ITEM_POSE.last().pose());
        MAIN_GOAL.set(GOALS.main);
        CONTACT_GOAL[leftMain ? 1 : 0].set(MAIN_GOAL);
        ITEM_TO_ENTITY.transformPosition(MAIN_GOAL);
        if (supportGoal) {
            SUPPORT_GOAL.set(GOALS.support);
            CONTACT_GOAL[supportArm].set(SUPPORT_GOAL);
            ITEM_TO_ENTITY.transformPosition(SUPPORT_GOAL);
        }
        if (busy) {
            ModelPart arm = supportSide == HumanoidArm.LEFT ? model.leftArm : model.rightArm;
            float body = player.yBodyRotO + pt * Mth.wrapDegrees(player.yBodyRot - player.yBodyRotO);
            OffHand.wrist(player, Mth.wrapDegrees(player.getViewYRot(pt) - body), player.getViewXRot(pt),
                    OffHandView.raise((AbstractClientPlayer) player), OFF_GOAL.set(arm.x, arm.y, arm.z).div(16));
            if (STATE.supportActive) SUPPORT_GOAL.lerp(OFF_GOAL, off);
            else SUPPORT_GOAL.set(OFF_GOAL);
            STATE.supportActive = true;
        }
        if (posed && HelpingHands.helped(player)) barrelGrab(player);
        float help = HelpingHands.weight(player, pt);
        if (help > 0 && helpGoal(player, pt)) {
            if (STATE.supportActive) SUPPORT_GOAL.lerp(HELP_GOAL, help);
            else SUPPORT_GOAL.set(HELP_GOAL);
            STATE.supportActive = true;
        }
        if (!part(STATE.main, model, mainSide, MAIN_GOAL, leftMain)) return null;
        target(player, mainSide, MAIN_GOAL);
        contact(STATE.main, entityPose);
        if (mainSide == HumanoidArm.RIGHT && !onScreen()) {
            STATE.main.lower.transformPosition(0, (STATE.main.skin.wristY() - STATE.main.skin.elbowY()) / 16F,
                    0, WRIST);
            entityPose.transformPosition(WRIST);
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            DrawProbe probe = DrawProbe.PROBE.get();
            if (probe.on()) probe.grip(player, camera.add(WRIST.x, WRIST.y, WRIST.z));
        }
        if (STATE.supportActive) {
            STATE.supportActive = part(STATE.support, model, supportSide, SUPPORT_GOAL,
                    supportSide == HumanoidArm.LEFT);
            if (STATE.supportActive) {
                target(player, supportSide, SUPPORT_GOAL);
                if (!busy) contact(STATE.support, entityPose);
            }
            // The item arm carries the gun transform: turning it would move the gun.
            if (STATE.supportActive && supportSide != heldArm) followSolvedArm(STATE.support);
        }
        if (!STATE.supportActive && supportGoal) authored(model, supportSide, entityPose);
        return STATE;
    }

    private static final Vector3f HELP_GOAL = new Vector3f();

    /** Drawn gun's {@code barrel_grab} -> {@link HelpingHands#drawn}. */
    private static void barrelGrab(Player gunner) {
        Minecraft mc = Minecraft.getInstance();
        if (gunner == mc.player && mc.options.getCameraType().isFirstPerson()) return;
        GunPoser poser = ThirdPersonGuns.poser();
        int slot = poser.roleSlot(RigRole.BARREL_GRAB);
        if (slot < 0) return;
        ITEM_POSE.last().pose().transformPosition(poser.palette[slot].getTranslation(WRIST));
        HelpingHands.drawn(gunner, Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                .add(WRIST.x, WRIST.y, WRIST.z));
    }

    /** {@link HelpingHands#goal} -> {@link #HELP_GOAL}, entity frame ({@link #ENTITY_INVERSE} set). */
    private static boolean helpGoal(Player player, float pt) {
        Vec3 at = HelpingHands.goal(player, pt);
        if (at == null) return false;
        Vec3 d = at.subtract(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
        ENTITY_INVERSE.transformPosition(HELP_GOAL.set((float) d.x, (float) d.y, (float) d.z));
        return true;
    }

    /** No gun: both arms on the barrel; null => not helping. */
    @Nullable
    private static State helping(Player player, PlayerModel<?> model, Matrix4fc entityPose, float pt) {
        float w = HelpingHands.weight(player, pt);
        ENTITY_INVERSE.set(entityPose).invertAffine();
        if (w <= 0 || !helpGoal(player, pt)) return null;
        if (!helpingArm(STATE.main, model, HumanoidArm.RIGHT, w)) return null;
        STATE.supportActive = helpingArm(STATE.support, model, HumanoidArm.LEFT, w);
        return STATE;
    }

    /** Vanilla arm's fist end -> goal by {@code w}. */
    private static boolean helpingArm(PartState state, PlayerModel<?> model, HumanoidArm side, float w) {
        boolean left = side == HumanoidArm.LEFT;
        AUTHORED.setIdentity();
        (left ? model.leftArm : model.rightArm).translateAndRotate(AUTHORED);
        AUTHORED.last().pose().transformPosition((left ? 1 : -1) / 16F, 10 / 16F, 0, POINT);
        if (!part(state, model, side, SUPPORT_GOAL.set(POINT).lerp(HELP_GOAL, w), left)) return false;
        followSolvedArm(state);
        return true;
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

    /** ADS / lowered-carry weights settle in this many seconds. */
    private static final float SETTLE_S = 0.15F, CARRY_SETTLE_S = 0.25F;
    /** Support arm gun <-> off-hand item. */
    private static final float OFF_SETTLE_S = 0.08F;
    private static final Map<Player, float[]> OFF = new WeakHashMap<>();
    private static final Vector3f OFF_GOAL = new Vector3f();
    private static final Vector3f POLE = new Vector3f();
    private static final GunSeat SEATER = new GunSeat();
    private static final Matrix3f TO_MODEL = new Matrix3f();
    /** Hand goals of the current {@link #prepare}, entity frame. */
    private static final Vector3f MAIN_GOAL = new Vector3f(), SUPPORT_GOAL = new Vector3f(), POINT = new Vector3f(),
            BUTT = new Vector3f(), LINE = new Vector3f();
    private static final Matrix4f BUTT_FRAME = new Matrix4f(), TURN = new Matrix4f(), WAIST = new Matrix4f();
    private static final Map<Player, float[]> WELD = new WeakHashMap<>(), CARRY = new WeakHashMap<>();
    private static final Map<GunDef, Line> LINES = new IdentityHashMap<>();
    /** Drawn gun model frame of {@link #seated}'s current draw, camera-relative. */
    private static final Matrix4f SEAT = new Matrix4f();
    @Nullable private static Player seated;
    private static final PoseStack PART_POSE = new PoseStack();

    /** Gun model frame {@link #prepare} seated for {@code player}'s current draw, camera-relative; null => item chain. */
    @Nullable
    public static Matrix4fc seat(@Nullable Player player) {
        return player != null && player == seated ? SEAT : null;
    }

    /**
     * {@code gun} (model frame, camera-relative) re-placed from the body ({@link GunSeat}); ADS / carry eased here.
     * Clip item channels unused.
     */
    private static void seat(Player player, PlayerModel<?> model, ItemStack stack, GunDef def,
                             PackItemAppearance appearance, ItemDisplayContext context, SemanticRig rig,
                             HumanoidArm side, boolean acting, float kick, Matrix4fc entityPose, boolean support, float pt,
                             Matrix4f gun) {
        float dt = Minecraft.getInstance().getTimer().getRealtimeDeltaTicks() / 20F;
        float aim = ease(WELD, player, acting ? 0 : AhfHooks.gunAimProgress(player), dt, SETTLE_S);
        float carry = ease(CARRY, player, player.isSprinting() && !acting ? 1 - aim : 0, dt, CARRY_SETTLE_S);
        boolean stocked = rig.has(RigRole.BUTT) && appearance.idleFrame(stack, context, RigRole.BUTT, BUTT_FRAME) != null;
        Matrix4fc line = aim > 0 ? line(def, stack) : null;

        PART_POSE.setIdentity();
        BodyRenderer.handPre(model, ((BodyRenderer.SlimArms) model).ahf$slim(), PART_POSE);
        SEATER.waist.set(PART_POSE.last().pose());
        read(model.head, SEATER.part[PoseClip.HEAD]);
        read(model.body, SEATER.part[PoseClip.TORSO]);
        read(model.rightArm, SEATER.part[PoseClip.RIGHT_ARM]);
        read(model.leftArm, SEATER.part[PoseClip.LEFT_ARM]);
        SEATER.arm[0] = SEGMENTS.computeIfAbsent(model.rightArm, ThirdPersonArmAdapter::landmarks);
        SEATER.arm[1] = SEGMENTS.computeIfAbsent(model.leftArm, ThirdPersonArmAdapter::landmarks);
        gun.mulLocal(ENTITY_INVERSE);
        SEATER.place(gun, player.getViewXRot(pt), player.getViewYRot(pt),
                (onScreen() ? ENTITY_INVERSE.mul(ThirdPersonAnim.base(), TURN) : ENTITY_INVERSE)
                        .normalize3x3(TO_MODEL), side == HumanoidArm.RIGHT,
                stocked ? BUTT_FRAME.getTranslation(BUTT) : null, MAIN_REST, line == null ? null : line.getTranslation(LINE),
                GOALS.main, support ? GOALS.support : null, aim, carry, kick, GunSeat.Rest.of(def),
                PoseOverrides.effective(def).hipOffset().z());
        gun.mulLocal(entityPose);
        SEAT.set(gun);
        seated = player;
    }

    private static boolean onScreen() {
        return RenderSystem.getVertexSorting() == VertexSorting.ORTHOGRAPHIC_Z;
    }

    private static void read(ModelPart p, float[] out) {
        out[0] = p.x;
        out[1] = p.y;
        out[2] = p.z;
        out[3] = p.xRot;
        out[4] = p.yRot;
        out[5] = p.zRot;
    }

    /** Per-player weight eased toward {@code target} over {@code seconds}. */
    private static float ease(Map<Player, float[]> map, Player player, float target, float dt, float seconds) {
        float[] w = map.computeIfAbsent(player, p -> new float[1]);
        w[0] += (target - w[0]) * (1F - (float) Math.exp(-dt / seconds));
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

    public static void drawing(@Nullable LivingEntity wearer) {
        armed = wearer;
    }

    /** Armour layer start: solved arms back on for {@code wearer}'s pieces => armour limbs = skin limbs. */
    public static void armour(LivingEntity wearer) {
        if (armed == wearer) STATE.apply();
    }

    public static void onRenderPlayerPost(RenderPlayerEvent.Post e) {
        if (lastContactPlayer == e.getEntity()) {
            lastContactPlayer = null;
        }
        if (seated == e.getEntity()) {
            seated = null;
        }
    }

    private static boolean part(PartState state, PlayerModel<?> model, HumanoidArm side, Vector3fc target,
                                boolean left) {
        ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        if (!arm.visible || arm.skipDraw) return false;
        state.side = side;
        state.arm = arm;
        state.skin = SEGMENTS.computeIfAbsent(arm, ThirdPersonArmAdapter::landmarks);
        // Shoulder rides the bent chest: solve in the unbent frame, frames back through the waist bend (override
        // frames are drawn as given; unbent root => shoulder 0.15-0.2 m off its socket under a leaning chest)
        PART_POSE.setIdentity();
        BodyRenderer.handPre(model, ((BodyRenderer.SlimArms) model).ahf$slim(), PART_POSE);
        WAIST.set(PART_POSE.last().pose());
        WAIST.invertAffine(TURN).transformPosition(target, POINT);
        IK[left ? 1 : 0].solve(arm.x, arm.y, arm.z, state.skin, POINT,
                ArmSolver.hangPole(SEATER.elbowDown, left, TURN, POLE), state.upper, state.lower);
        state.upper.mulLocal(WAIST);
        state.lower.mulLocal(WAIST);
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
