package com.wf.mineassault.anim;

import com.wf.ahf.hook.AhfHooks;
import com.wf.ahf.pose.GunPoses;
import com.wf.ahf.pose.PoseClip;
import com.wf.ahf.rig.ArmSolver;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Third-person gun placement from the body, one rule for the drawn gun ({@code view.ThirdPersonArmAdapter}) and the
 * server rig ({@link ServerGunMotion}). Player model space, blocks ({@code +Y} down, {@code -Z} forward). Stateless:
 * callers ease {@code aim} / {@code carry}. Instance = scratch: one thread.
 */
public final class GunSeat {
    /**
     * Shoulder pocket, body part frame, blocks (x toward the gun side): ahead of the chest front (half depth 0.125) by
     * the plate's dip into a chest leaned over a level gun (x {@code HeldPose.THIRD_PERSON_SCALE}) + the kick.
     */
    private static final float POCKET_X = 0.2F, POCKET_Y = 0.185F, POCKET_Z = -0.165F;
    /** Launcher sets ({@link PoseSets#RPG}): {@code butt} = tube underside on the shoulder top, tube clear of the head (half width 0.25). */
    private static final float SHOULDER_X = 0.33F, SHOULDER_Y = -0.01F, SHOULDER_Z = 0F;
    /** {@link GunDef.Hold#HIP}: main grip beside the hip, body part frame, blocks (x toward the gun side). */
    private static final float HIP_X = 0.36F, HIP_Y = 0.58F, HIP_Z = -0.02F;
    /** Stockless grip from the gun-side eye, m: along the look, down, toward the gun side. */
    private static final float PISTOL_FWD = 0.52F, PISTOL_DOWN = 0.20F, PISTOL_SIDE = 0.02F;
    /** Sprint carry: muzzle down / toward the support side, rad. */
    private static final float CARRY_PITCH = (float) Math.toRadians(38), CARRY_YAW = (float) Math.toRadians(28);
    /** Shot kick at its peak: muzzle rise (stocked / stockless), rad; gun back along the barrel, m. */
    private static final float KICK_RISE = (float) Math.toRadians(5), KICK_RISE_PISTOL = (float) Math.toRadians(10),
            KICK_BACK = 0.03F;
    /** Kick attack, decay time constant, s. */
    private static final float KICK_ATTACK = 0.02F, KICK_DECAY = 0.1F;
    /** Reach bound: share of the arm (pivot -> elbow -> fist) under {@code ArmSolver}'s 0.97 clamp. */
    private static final float REACH = 0.96F;
    private static final int REACH_PASSES = 4;
    /** Soft chest clearance: plate left sunk past the pocket <= this, blocks. Hard => hands 15-29 cm off the grips (M4). */
    private static final float SINK = 0.06F;
    /** Cheek weld head turn, rad. */
    private static final float HEAD_PITCH = (float) Math.toRadians(14), HEAD_ROLL = (float) Math.toRadians(12);
    /** Gun-side eye, head part px: x off the midline (stocked: outer eye edge, plate toward the pocket), above the neck, ahead of the face. */
    private static final float EYE_X = 2F, STOCK_EYE_X = 3F, EYE_Y = -3.5F, EYE_Z = -4.5F;
    /** Model blocks per world metre (player model scale 0.9375). */
    private static final float UNIT = 1 / 0.9375F;

    /** What carries the gun. */
    public enum Rest {
        /** {@code butt} in the shoulder pocket; no {@code butt} => grip ahead of the eye. */
        CHEST,
        /** {@code butt} on the shoulder top. */
        SHOULDER,
        /** Grip at the hip, {@code butt} ignored; ADS raises it to the eye. */
        HIP;

        public static Rest of(GunDef def) {
            return def.pose().hold() == GunDef.Hold.HIP ? HIP : PoseSets.of(def).equals(PoseSets.RPG) ? SHOULDER : CHEST;
        }
    }

    /** In: upper-body (waist) bend the head + arms ride. */
    public final Matrix4f waist = new Matrix4f();
    /** In: {@link PoseClip} HEAD, TORSO, RIGHT_ARM, LEFT_ARM channels: pivot px, {@code xRot, yRot, zRot}. */
    public final float[][] part = new float[4][6];
    /** In: arm cubes, right / left. */
    public final ArmSolver.Landmarks[] arm = new ArmSolver.Landmarks[2];
    /** Out: world down, model space. */
    public final Vector3f down = new Vector3f();
    /**
     * Out: down of the uncarried, unkicked look frame, model space: elbow hang ({@code ArmSolver.hangPole}). World down
     * FORBIDDEN: looking down => parallel to shoulder -> fist, elbow = outward bias alone (flared).
     */
    public final Vector3f elbowDown = new Vector3f();

    private final Vector3f look = new Vector3f(), up = new Vector3f(), side = new Vector3f(), right = new Vector3f(),
            b0 = new Vector3f(), u0 = new Vector3f(), s0 = new Vector3f(), eye = new Vector3f(), point = new Vector3f(),
            shift = new Vector3f(), line = new Vector3f(), across = new Vector3f(), shoulder = new Vector3f();
    private final Matrix3f from = new Matrix3f(), to = new Matrix3f();
    private final Matrix4f turn = new Matrix4f(), m = new Matrix4f();

    /** Motion that owns the hands (reload, inspect, ..): no ADS weld, no carry. */
    public static boolean acting(@Nullable GunAction a) {
        return a != null && a != GunAction.IDLE && a != GunAction.IDLE_EMPTY && a != GunAction.FIRE
                && a != GunAction.FIRE_LAST;
    }

    /** Shot kick 0..1 of a sampled gun step ({@code GunAnimator.Sample}): {@code elapsed} s into fire step {@code a}. */
    public static float kick(@Nullable GunAction a, float elapsed) {
        if (a != GunAction.FIRE && a != GunAction.FIRE_LAST || elapsed < 0) {
            return 0;
        }
        return elapsed < KICK_ATTACK ? elapsed / KICK_ATTACK : (float) Math.exp((KICK_ATTACK - elapsed) / KICK_DECAY);
    }

    /** AHF {@code HeadTurn}: cheek weld by the ADS progress, head rolled toward the gun side when stocked. */
    public static boolean headTurn(LivingEntity e, float[] out) {
        if (!(e instanceof Player p)) {
            return false;
        }
        ItemStack stack = Guns.held(p);
        if (stack == null) {
            return false;
        }
        GunDef def = ((GunItem) stack.getItem()).def();
        SemanticRig rig = MineAssault.content().semanticRigs().get(def.id());
        float aim = AhfHooks.gunAimProgress(e);
        if (aim <= 0 || !GunArmOwnership.drives(p, rig) || Sights.active(def, Guns.state(stack)).eyeFrame() == null) {
            return false;
        }
        HumanoidArm arm = stack == p.getMainHandItem() ? p.getMainArm() : p.getMainArm().getOpposite();
        float speed = e.level().isClientSide ? e.walkAnimation.speed(1) : GunPoses.walkSpeed(e);
        if (PoseSets.leftShoulder(GunPoses.select(e, Math.min(speed, 1)))) {
            arm = arm.getOpposite();
        }
        out[0] = HEAD_PITCH * aim;
        out[1] = rig.has(RigRole.BUTT) ? (arm == HumanoidArm.RIGHT ? -HEAD_ROLL : HEAD_ROLL) * aim : 0;
        return true;
    }

    /**
     * {@code gun} (gun model -> player model space) re-placed: barrel on the look (sprint: lowered carry), up
     * vertical; {@code butt} in the grip side's shoulder pocket ({@link Rest#SHOULDER}: on the shoulder top; null:
     * {@code grip} ahead of the eye; {@link Rest#HIP}: {@code grip} at the hip); ADS => across
     * the sight line onto the head's eye; then pulled inside both arms' reach.
     *
     * @param pitch   view pitch, {@code yaw} view yaw, deg: look frame from the angles (from the look vector => up /
     *                right undefined at +-90, flipping with the sign of float {@code cos})
     * @param toModel world direction -> model space
     * @param butt    stock plate, {@code grip} main grip, {@code sight} active sight's eye point: gun model units
     * @param aim     ADS weld 0..1 ({@code sight} null => 0), {@code carry} sprint carry 0..1, {@code kick}
     *                {@link #kick}
     * @param hipBack {@link Rest#HIP}: grip further back, m ({@link GunDef.Pose#hipOffset} z; < 0 ignored)
     */
    public void place(Matrix4f gun, float pitch, float yaw, Matrix3fc toModel, boolean rightSide, @Nullable Vector3fc butt,
                      Vector3fc grip, @Nullable Vector3fc sight, Vector3fc mainGoal, @Nullable Vector3fc supportGoal,
                      float aim, float carry, float kick, Rest rest, float hipBack) {
        float out = rightSide ? 1 : -1;
        boolean onShoulder = rest == Rest.SHOULDER;
        if (rest == Rest.HIP) {
            butt = null;
        }
        if (sight == null) {
            aim = 0;
        }
        direction(pitch, yaw, look);
        direction(pitch - 90, yaw, up);
        look.cross(up, right);
        toModel.transform(elbowDown.set(up).negate());
        if (carry > 0) {
            // muzzle toward the support side: about world up, then down
            float turn = out * CARRY_YAW * carry;
            look.rotateY(turn);
            up.rotateY(turn);
            right.rotateY(turn);
            look.rotateAxis(-CARRY_PITCH * carry, right.x, right.y, right.z);
            up.rotateAxis(-CARRY_PITCH * carry, right.x, right.y, right.z);
        }
        if (kick > 0) {
            float rise = (butt == null ? KICK_RISE_PISTOL : KICK_RISE) * kick;
            look.rotateAxis(rise, right.x, right.y, right.z);
            up.rotateAxis(rise, right.x, right.y, right.z);
        }
        toModel.transform(look);
        toModel.transform(up);
        toModel.transform(right);
        toModel.transform(down.set(0, -1, 0));
        up.cross(look, side);
        gun.transformDirection(b0.set(0, 0, -1)).normalize();
        gun.transformDirection(u0.set(0, 1, 0));
        u0.fma(-u0.dot(b0), b0).normalize();
        u0.cross(b0, s0);
        from.set(s0, u0, b0);
        to.set(side, up, look).mul(from.transpose());
        gun.mulLocal(turn.set(to));

        part(PoseClip.HEAD).transformPosition(-out * (butt == null || onShoulder ? EYE_X : STOCK_EYE_X) / 16F, EYE_Y / 16F, EYE_Z / 16F, eye);
        if (butt != null) {
            gun.transformPosition(butt, point);
            part(PoseClip.TORSO).transformPosition(-out * (onShoulder ? SHOULDER_X : POCKET_X),
                    onShoulder ? SHOULDER_Y : POCKET_Y, onShoulder ? SHOULDER_Z : POCKET_Z, shift).sub(point);
        } else {
            gun.transformPosition(grip, point);
            shift.set(eye).fma(UNIT * PISTOL_FWD, look).fma(UNIT * out * PISTOL_SIDE, right)
                    .fma(UNIT * PISTOL_DOWN * (1 - aim), down);
            if (rest == Rest.HIP) {
                shift.lerp(part(PoseClip.TORSO).transformPosition(-out * HIP_X, HIP_Y, HIP_Z + UNIT * Math.max(hipBack, 0), across),
                        1 - aim);
            }
            shift.sub(point);
        }
        if (aim > 0) {
            gun.transformPosition(sight, line).add(shift);
            across.set(eye).sub(line);
            across.fma(-across.dot(look), look);
            shift.fma(aim, across);
        }
        int main = rightSide ? 0 : 1;
        for (int i = 0; i < REACH_PASSES; i++) {
            if (supportGoal != null) {
                reach(1 - main, gun, supportGoal);
            }
            reach(main, gun, mainGoal);
        }
        if (butt != null && !onShoulder) {
            // reach pull-in (long guns, far support grip) sinks the plate into the chest: back out (soft)
            turn.set(part(PoseClip.TORSO)).invertAffine();
            turn.transformPosition(gun.transformPosition(butt, point).add(shift), across);
            turn.transformDirection(look, line);
            float sunk = across.z - POCKET_Z;
            if (line.z < -0.3F && sunk > 0) {
                // hip: chest normal; along the look (torso turned ~30 deg) => butt slides across the chest. ADS: look (weld)
                across.set(line).div(-line.z);
                line.set(0, 0, -1).lerp(across, aim);
                shift.fma(sunk - SINK * (1 - (float) Math.exp(-sunk / SINK)), part(PoseClip.TORSO).transformDirection(line));
            }
        }
        shift.fma(-UNIT * KICK_BACK * kick, look);
        gun.translateLocal(shift);
    }

    /** {@code Vec3.directionFromRotation}, float. */
    private static void direction(float pitchDeg, float yawDeg, Vector3f out) {
        float p = pitchDeg * Mth.DEG_TO_RAD, y = yawDeg * Mth.DEG_TO_RAD, c = Mth.cos(p);
        out.set(-Mth.sin(y) * c, -Mth.sin(p), Mth.cos(y) * c);
    }

    /** {@code waist x part}: part px frame -> model blocks. */
    private Matrix4f part(int bone) {
        float[] p = part[bone];
        return m.set(waist).translate(p[0] / 16F, p[1] / 16F, p[2] / 16F).rotateZYX(p[5], p[4], p[3]);
    }

    /** {@link #shift} moved so {@code gun x goal + shift} lies within arm {@code side}'s (0 right, 1 left) solve reach + soft shoulder slack. */
    private void reach(int side, Matrix4f gun, Vector3fc goal) {
        float[] p = part[PoseClip.RIGHT_ARM + side];
        ArmSolver.Landmarks lm = arm[side];
        waist.transformPosition(p[0] / 16F, p[1] / 16F, p[2] / 16F, shoulder);
        float r = (point.set(lm.centerX(), lm.elbowY(), lm.centerZ()).length() + lm.wristY() - lm.elbowY()) / 16F * REACH;
        gun.transformPosition(goal, point).add(shift).sub(shoulder);
        float d = point.length();
        if (d > r) {
            shift.fma((r + ArmSolver.slack(d - r)) / d - 1, point);
        }
    }
}
