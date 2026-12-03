package com.wf.mineassault.anim;

import com.norwood.ahf.hook.AhfHooks;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.stance.AhfStance;
import com.wf.gemrender.gltf.GltfSkeleton;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.HeldPose;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;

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
    private static final Vector3f ZERO = new Vector3f(), GRIP = new Vector3f(), MAIN = new Vector3f(),
            SUPPORT = new Vector3f(), LEFT_GRIP = new Vector3f();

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
        ItemStack stack = held(p);
        if (stack != null) {
            entry(p, (GunItem) stack.getItem(), Guns.state(stack), stamp / 20F).track.event(a, stamp / 20F);
        }
    }

    private static synchronized int targets(LivingEntity e, AhfHooks.HandFrame frame, long tick, Vector3f right,
                                            Vector3f leftHand) {
        // Mirrors ThirdPersonArmAdapter.prepare's bail-outs: weapons blocked (DOWNED) / climbing => stance owns arms.
        if (!(e instanceof ServerPlayer p) || p.isInvisible() || AhfStance.weaponsBlocked(p)
                || AhfStance.climb(p, 1.0F) > 0.0F) {
            return 0;
        }
        ItemStack stack = held(p);
        if (stack == null) {
            return 0;
        }
        GunItem item = (GunItem) stack.getItem();
        GunPoser poser = poser(item.def());
        if (poser == null) {
            return 0;
        }
        float now = tick / 20F;
        GunState s = Guns.state(stack);
        entry(p, item, s, now).track.sample(s, now, SAMPLE);
        poser.grip(GunPoser.grip(item.def(), s));
        poser.under(GunPoser.armed(item.def(), s, content.skeletons()::get));
        poser.blendState(SAMPLE);
        poser.compose();
        GunPoses.Selection sel = GunPoses.select(p, Math.min(GunPoses.walkSpeed(p), 1.0F));
        boolean left = sel != null && sel.mirror();
        if (left) poser.mirrorBody(SAMPLE);
        poser.touch(0, ZERO, 0);
        poser.touch(1, ZERO, 0);
        poser.resolveHands(IDENTITY, SAMPLE);
        HumanoidArm arm = stack == p.getMainHandItem() ? p.getMainArm() : p.getMainArm().getOpposite();
        HeldPose.thirdPerson(item.def().display().thirdPerson(), arm == HumanoidArm.LEFT, frame.heldItem(arm, FRAME));
        int mask = 0;
        // Left shoulder: as ThirdPersonArmAdapter, the other arm takes the grip_right hand; side bolt work stays on that
        // side's arm
        HumanoidArm mainArm = left ? arm.getOpposite() : arm;
        Vector3fc main = poser.hand(0);
        boolean grip = left && main != null && poser.rightGrip(GRIP);
        float work = grip ? poser.rightWork(false) : 0, hold = grip ? poser.rightWork(true) : 0;
        Vector3fc support = poser.hand(1);
        boolean leftGrip = left && main != null && support != null && poser.leftGrip(LEFT_GRIP);
        float leftWork = leftGrip ? poser.leftWork(false) : 0, leftHold = leftGrip ? poser.leftWork(true) : 0;
        if (main != null) {
            MAIN.set(main).lerp(GRIP, hold);
            if (leftWork > 0) MAIN.lerp(support, leftWork);
            FRAME.transformPosition(MAIN, mainArm == HumanoidArm.RIGHT ? right : leftHand);
            mask |= 1 << mainArm.ordinal();
        }
        if (support != null || work > 0) {
            HumanoidArm other = mainArm.getOpposite();
            if (support == null) SUPPORT.set(main);
            else SUPPORT.set(support).lerp(main, work).lerp(LEFT_GRIP, leftHold);
            FRAME.transformPosition(SUPPORT, other == HumanoidArm.RIGHT ? right : leftHand);
            mask |= 1 << other.ordinal();
        }
        return mask;
    }

    /** Main hand gun, else off hand gun (as the drawn arms); null none. */
    @Nullable
    private static ItemStack held(ServerPlayer p) {
        ItemStack stack = p.getMainHandItem();
        if (stack.getItem() instanceof GunItem) {
            return stack;
        }
        stack = p.getOffhandItem();
        return stack.getItem() instanceof GunItem ? stack : null;
    }

    private static Entry entry(ServerPlayer p, GunItem item, GunState s, float now) {
        Entry en = ENTRIES.computeIfAbsent(p, k -> new Entry());
        if (en.held != item) {
            en.held = item;
            en.track = new GunMotionTrack(item.def(), s, now);
        }
        return en;
    }

    /** Null: no semantic GRIP_RIGHT (drawn arms keep the body clip) or no skeleton. */
    @Nullable
    private static GunPoser poser(GunDef def) {
        Content c = MineAssault.content();
        if (c != content) {
            content = c;
            POSERS.clear();
        }
        return POSERS.computeIfAbsent(def, d -> {
            SemanticRig semantic = c.semanticRigs().get(d.id());
            GltfSkeleton skeleton = c.skeletons().get(d.display().model());
            if (semantic == null || !semantic.has(RigRole.GRIP_RIGHT) || skeleton == null) {
                return Optional.empty();
            }
            GunPoser poser = new GunPoser(skeleton, d, semantic, c.motionTargets().get(d.display().model()),
                    c.skeletons()::get);
            poser.warm();
            return Optional.of(poser);
        }).orElse(null);
    }
}
