package com.wf.mineassault.anim;

import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.GunPoses;
import com.wf.ahf.pose.PoseClip;
import com.wf.ahf.rig.ArmSolver;
import com.wf.gemrender.gltf.GltfSkeleton;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.OffHand;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.HeldPose;
import com.wf.wflib.armor.api.shield.Shields;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Server rig arms on the gun motion clients draw ({@code client.view.ThirdPersonGuns}): per holder a
 * {@link GunMotionTrack} fed the stamped {@code GunEvent}s at their stamp, sampled at the rig's tick =>
 * {@link GunPoser} hands -> {@link AhfHooks.HandTargets}. Server thread.
 */
public final class ServerGunMotion {
    private static final Map<ServerPlayer, Entry> ENTRIES = new WeakHashMap<>();
    /** Per def of {@link #content}; empty => no posable model. */
    private static final Map<GunDef, Optional<GunPoser>> POSERS = new IdentityHashMap<>();
    @Nullable
    private static Content content;
    private static final GunAnimator.Sample SAMPLE = new GunAnimator.Sample();
    private static final Matrix4f FRAME = new Matrix4f();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final ArmGoals GOALS = new ArmGoals();
    private static final GunSeat SEAT = new GunSeat();
    private static final Matrix3f TO_MODEL = new Matrix3f();
    private static final Vector3f[] AXIS = {new Vector3f(), new Vector3f(), new Vector3f()};
    private static final Vector3f BUTT = new Vector3f(), GRIP = new Vector3f(), LINE = new Vector3f();
    /** Arm on grip_right of the last {@link #seat}. */
    private static HumanoidArm mainArm;
    /** Its support arm is on the off-hand item. */
    private static boolean offArm;

    private static final class Entry {
        GunItem held;
        GunMotionTrack track;
    }

    private ServerGunMotion() {
    }

    public static void register() {
        AhfHooks.addHandTargets(ServerGunMotion::targets);
    }

    /** {@code p}'s gun step {@code a} stamped {@code stamp} ({@code EntityHistory.broadcastTick}). */
    public static synchronized void event(ServerPlayer p, GunAction a, long stamp) {
        ItemStack stack = Guns.held(p);
        if (stack != null) {
            entry(p, (GunItem) stack.getItem(), Guns.state(stack), stamp / 20F).track.event(a, stamp / 20F);
        }
    }

    private static synchronized int targets(LivingEntity e, AhfHooks.HandFrame frame, long tick, Vector3f right,
                                            Vector3f leftHand) {
        if (seat(e, frame, tick) == null) {
            return 0;
        }
        int mask = 0;
        if (GOALS.hasMain) {
            FRAME.transformPosition(GOALS.main, mainArm == HumanoidArm.RIGHT ? right : leftHand);
            mask |= 1 << mainArm.ordinal();
        }
        if (offArm) {
            HumanoidArm other = mainArm.getOpposite();
            Vector3f wrist = other == HumanoidArm.RIGHT ? right : leftHand;
            float[] arm = SEAT.part[other == HumanoidArm.RIGHT ? PoseClip.RIGHT_ARM : PoseClip.LEFT_ARM];
            OffHand.wrist(e, Mth.wrapDegrees(e.getYHeadRot() - e.yBodyRot), e.getXRot(), Shields.raised(e) ? 1 : 0,
                    wrist.set(arm[0], arm[1], arm[2]).div(16));
            mask |= 1 << other.ordinal();
        } else if (GOALS.supportActive) {
            HumanoidArm other = mainArm.getOpposite();
            FRAME.transformPosition(GOALS.support, other == HumanoidArm.RIGHT ? right : leftHand);
            mask |= 1 << other.ordinal();
        }
        return mask;
    }

    /**
     * {@code e}'s gun model -> rig model space (blocks) at {@code tick}, seated as drawn ({@link GunSeat}; ADS / carry
     * weights uneased); {@link #GOALS} solved. Null => no posable gun. Scratch: valid until the next call.
     */
    @Nullable
    static synchronized Matrix4f seat(LivingEntity e, AhfHooks.HandFrame frame, long tick) {
        if (!(e instanceof ServerPlayer p)) {
            return null;
        }
        ItemStack stack = Guns.held(p);
        if (stack == null) {
            return null;
        }
        GunItem item = (GunItem) stack.getItem();
        SemanticRig rig = MineAssault.content().semanticRigs().get(item.def().id());
        GunPoser poser = GunArmOwnership.drives(p, rig) ? poser(item.def(), rig) : null;
        if (poser == null) {
            return null;
        }
        float now = tick / 20F;
        GunState s = Guns.state(stack);
        entry(p, item, s, now).track.sample(s, now, SAMPLE);
        GunPoses.Selection sel = GunPoses.select(p, Math.min(GunPoses.walkSpeed(p), 1.0F));
        boolean busy = OffHand.busy(p), left = !busy && PoseSets.leftShoulder(sel);
        poser.solveHands(GunPoser.grip(item.def(), s), GunPoser.armed(item.def(), s, content.skeletons()::get), SAMPLE,
                left, IDENTITY);
        HumanoidArm arm = stack == p.getMainHandItem() ? p.getMainArm() : p.getMainArm().getOpposite();
        HeldPose.thirdPerson(item.def().display().thirdPerson(), arm == HumanoidArm.LEFT, frame.heldItem(arm, FRAME));
        // Left shoulder: the other arm takes the grip_right hand
        mainArm = left ? arm.getOpposite() : arm;
        GOALS.solve(poser, left, null, null, false);
        offArm = false;
        if (!GOALS.hasMain || !poser.rightGrip(GRIP)) {
            return FRAME;
        }
        offArm = busy && !GunSeat.acting(SAMPLE.action);
        frame.upper(SEAT.waist);
        for (int b = 0; b < SEAT.part.length; b++) {
            frame.part(b, SEAT.part[b]);
        }
        SEAT.arm[0] = ArmSolver.Landmarks.vanilla(false, frame.slim());
        SEAT.arm[1] = ArmSolver.Landmarks.vanilla(true, frame.slim());
        // columns = model images of the world axes
        TO_MODEL.set(frame.toModel(AXIS[0].set(1, 0, 0)), frame.toModel(AXIS[1].set(0, 1, 0)),
                frame.toModel(AXIS[2].set(0, 0, 1)));
        boolean acting = GunSeat.acting(SAMPLE.action);
        Matrix4f eye = acting ? null : Sights.active(item.def(), s).eyeFrame();
        float aim = eye == null ? 0 : AhfHooks.gunAimProgress(p);
        SEAT.place(FRAME, p.getViewXRot(1), p.getViewYRot(1), TO_MODEL,
                mainArm == HumanoidArm.RIGHT, rig.has(RigRole.BUTT) && poser.rolePoint(RigRole.BUTT, BUTT) ? BUTT : null,
                GRIP, eye == null ? null : eye.getTranslation(LINE), GOALS.main,
                GOALS.supportActive && !offArm ? GOALS.support : null, aim, p.isSprinting() && !acting ? 1 - aim : 0,
                GunSeat.kick(SAMPLE.action, SAMPLE.actionElapsed), GunSeat.Rest.of(item.def()),
                item.def().pose().hipOffset().z());
        return FRAME;
    }

    private static Entry entry(ServerPlayer p, GunItem item, GunState s, float now) {
        Entry en = ENTRIES.computeIfAbsent(p, k -> new Entry());
        if (en.held != item) {
            en.held = item;
            en.track = new GunMotionTrack(item.def(), s, now);
        }
        return en;
    }

    /** Null: no skeleton. */
    @Nullable
    private static GunPoser poser(GunDef def, SemanticRig semantic) {
        Content c = MineAssault.content();
        if (c != content) {
            content = c;
            POSERS.clear();
        }
        return POSERS.computeIfAbsent(def, d -> {
            GltfSkeleton skeleton = c.skeletons().get(d.display().model());
            if (skeleton == null) {
                return Optional.empty();
            }
            GunPoser poser = new GunPoser(skeleton, d, semantic, c.motionTargets().get(d.display().model()),
                    c.skeletons()::get);
            poser.warm();
            return Optional.of(poser);
        }).orElse(null);
    }
}
