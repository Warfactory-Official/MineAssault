package com.wf.mineassault.anim.gametest;

import com.norwood.ahf.geometry.Obb;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.rig.HumanoidRig;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceLogic;
import com.norwood.ahf.stance.StancePose;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.stance.gametest.StanceGameTest.req;
import static com.wf.mineassault.stance.gametest.StanceGameTest.stander;

/**
 * Server rig = AHF pose library (player-animator clips at rest frame), no PlayerAnimator on the server.
 * Rifle = {@code mineassault:rifle_default}; test LMG = {@code mineassault:minigun} (no {@code lie*} clips =>
 * procedural PRONE); test carbine = pack set {@code matestg:spread} (arms out sideways).
 */
@PrefixGameTestTemplate(false)
public final class ThirdPersonGameTest {
    private ThirdPersonGameTest() {
    }

    /**
     * hold_upper right arm (STALKER idle reblade, `ma.py tp-pose`): forearm forward, 26 deg inward to the low-ready grip
     * (hand twisted onto aim_upper's), elbow bent; procedural GunArmPose would hold it straight ahead.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void gunHoldArmsFromTheClip(GameTestHelper h) {
        FakePlayer p = clipArms(h);
        try {
            HumanoidRig.LocalRig rig = HumanoidRig.compute(p);
            Vec3 arm = rig.rightForearm.axisY();
            h.assertTrue(arm.distanceTo(new Vec3(-0.434, -0.115, 0.893)) < 0.1, "right forearm not hold_upper: " + arm);
            h.assertTrue(rig.rightArm.axisY().dot(arm) < 0.5, "right elbow not bent: " + rig.rightArm.axisY());
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Rifle stander, invisible => no gun hand targets ({@code ServerGunMotion}): arms = the pose library's. */
    private static FakePlayer clipArms(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        p.setInvisible(true);
        return p;
    }

    /**
     * Vanilla sneak: head centre - eye == standing's +-0.06 (unfitted STALKER crouch: 0.25 low); vanilla's -2/16
     * crouch render offset lifted out => not below standing's floor.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void sneakRigHeadAtTheEye(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        try {
            HumanoidRig.LocalRig standing = HumanoidRig.compute(p);
            double stand = standing.head.center().y - p.getEyeHeight();
            p.setPose(Pose.CROUCHING);
            HumanoidRig.LocalRig rig = HumanoidRig.compute(p);
            double sneak = rig.head.center().y - p.getEyeHeight();
            h.assertTrue(Math.abs(sneak - stand) < 0.06, "sneak head - eye " + sneak + ", standing " + stand);
            h.assertTrue(floor(rig) > floor(standing) - 0.03, "sneak rig " + floor(rig) + " below standing's "
                    + floor(standing));
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** KNEEL (crouch uppers, AHF kneel legs): head centre - eye 0.03 (upright aim torso: 0.26, head over the box). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void kneelRigHeadAtTheEye(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        double[] stand = new double[1];
        h.startSequence()
                .thenExecute(() -> {
                    stand[0] = HumanoidRig.compute(p).head.center().y - p.getEyeHeight();
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "kneel");
                })
                .thenIdle(20)
                .thenExecute(() -> {
                    double kneel = HumanoidRig.compute(p).head.center().y - p.getEyeHeight();
                    h.assertTrue(Math.abs(kneel - stand[0]) < 0.1, "kneel head - eye " + kneel + ", standing "
                            + stand[0]);
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }

    /** Fire clip moves the drawn head, never the eye: standing, KNEEL. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void fireClipLeavesTheEye(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        double[] eye = new double[1], head = new double[1];
        Runnable fire = () -> {
            eye[0] = p.getEyePosition().y - p.getY();
            head[0] = HumanoidRig.compute(p).head.center().y;
            GunPoses.playOnce(p, GunPoses.Once.FIRE);
        };
        Runnable check = () -> {
            double e = p.getEyePosition().y - p.getY();
            h.assertTrue(Math.abs(e - eye[0]) < 1e-6, "eye " + e + " moved from " + eye[0]);
            h.assertTrue(Math.abs(e - p.getEyeHeight()) < 1e-6, "eye " + e + " != posture eye " + p.getEyeHeight());
            double d = HumanoidRig.compute(p).head.center().y;
            h.assertTrue(Math.abs(d - head[0]) > 1e-4, "fire clip left the drawn head at " + d);
        };
        h.startSequence()
                .thenExecute(fire)
                .thenIdle(3)
                .thenExecute(check)
                .thenExecute(() -> h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "kneel"))
                .thenIdle(40)
                .thenExecute(fire)
                .thenIdle(3)
                .thenExecute(check)
                .thenExecute(p::discard)
                .thenSucceed();
    }

    private static double floor(HumanoidRig.LocalRig rig) {
        double y = Double.MAX_VALUE;
        for (HumanoidRig.LocalRig.Slot s : HumanoidRig.LocalRig.SLOTS) {
            Obb o = s.get(rig);
            y = Math.min(y, o.center().y - Math.abs(o.axisX().y) * o.half().x - Math.abs(o.axisY().y) * o.half().y
                    - Math.abs(o.axisZ().y) * o.half().z);
        }
        return y;
    }

    /** Pack pose set: hold_upper roll +-90 => arms horizontal sideways; rifle's forward. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void packPoseSetDrivesTheRig(GameTestHelper h) {
        FakePlayer p = clipArms(h);
        try {
            Vec3 rifle = HumanoidRig.compute(p).rightForearm.axisY();
            p.getInventory().items.set(0, new ItemStack(item("matestg:carbine")));
            Vec3 spread = HumanoidRig.compute(p).rightForearm.axisY();
            h.assertTrue(rifle.z > 0.8, "rifle right forearm " + rifle);
            h.assertTrue(Math.abs(spread.x) > 0.95, "matestg:spread right arm not sideways: " + spread);
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** lie: legs splayed asymmetrically (right 65 deg yaw); procedural PRONE legs +-0.1 rad, nearly parallel. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void proneFromTheLieClip(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.NONE)), "prone"))
                // transition clip owns the legs until settled
                .thenIdle((int) Math.ceil(1.0F / StanceLogic.LIE_RATE) + 1)
                .thenExecute(() -> {
                    h.assertTrue(p.getPose() == Pose.SWIMMING, "pose " + p.getPose());
                    double lie = legAngle(HumanoidRig.compute(p));
                    h.assertTrue(lie > 20, "rifle prone legs " + lie + " deg apart: not the lie clip");
                    p.getInventory().items.set(0, new ItemStack(item(GunGameTest.LMG.toString())));
                    double procedural = legAngle(HumanoidRig.compute(p));
                    h.assertTrue(procedural < 15, "minigun set (no lie) legs " + procedural + " deg apart, lie " + lie);
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }

    /**
     * Get-up (prone -> kneel): the dropped torso tips the hold's gun up to 0.55 into the floor; AHF arm lift keeps its
     * outline nodes ({@code GunOutline}) on / above it every tick.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void heldGunStaysAboveTheFloorInTransitions(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        double[] low = {Double.POSITIVE_INFINITY};
        int settle = (int) Math.ceil(1.0F / StanceLogic.LIE_RATE) + 1;
        GameTestSequence seq = h.startSequence()
                .thenExecute(() -> h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.NONE)), "prone"))
                .thenIdle(settle)
                .thenExecute(() -> h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "kneel"));
        for (int t = 0; t < settle; t++) {
            seq = seq.thenIdle(1).thenExecute(() -> {
                StancePose sp = StancePose.of(p, 1.0F);
                if (sp != null) {
                    low[0] = Math.min(low[0], HumanoidRig.heldLow(p, sp, 1.0F));
                }
            });
        }
        seq.thenExecute(() -> {
                    h.assertTrue(low[0] < Double.POSITIVE_INFINITY, "no held outline");
                    h.assertTrue(low[0] > -0.02, "held gun " + low[0] + " under the floor");
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }

    /**
     * Server fire one-shot: {@code normal_fire_upper} (hip -> shouldered kick) sampled by elapsed ticks moves the arms
     * off hold.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void fireClipPlaysOnTheServerRig(GameTestHelper h) {
        FakePlayer p = clipArms(h);
        Vec3[] hold = new Vec3[1];
        h.startSequence()
                .thenExecute(() -> {
                    hold[0] = HumanoidRig.compute(p).leftArm.center();
                    GunPoses.playOnce(p, GunPoses.Once.FIRE);
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    Vec3 now = HumanoidRig.compute(p).leftArm.center();
                    h.assertTrue(now.distanceTo(hold[0]) > 0.05, "left arm " + now + " still at hold " + hold[0]);
                })
                .thenIdle(20)
                .thenExecute(() -> {
                    Vec3 after = HumanoidRig.compute(p).leftArm.center();
                    h.assertTrue(after.distanceTo(hold[0]) < 1e-6, "clip over, arm " + after + " != hold " + hold[0]);
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }

    /**
     * Walking: the server walk (synced to trackers) advances from the displacement, and the stride clip follows its
     * phase (legs change with it; the rest frame would hold them).
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void strideFollowsTheWalkPhase(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        Vec3 start = p.position();
        Vec3[] legs = new Vec3[2];
        float[] walk = new float[2];
        GameTestSequence seq = h.startSequence();
        for (int i = 1; i <= 12; i++) {
            int k = i;
            seq.thenExecute(() -> p.setPos(start.x, start.y, start.z + 0.2 * k)).thenIdle(1);
            if (i == 10 || i == 12) {
                seq.thenExecute(() -> {
                    int j = k == 10 ? 0 : 1;
                    legs[j] = HumanoidRig.compute(p).rightLeg.axisY();
                    walk[j] = GunPoses.walkPos(p);
                });
            }
        }
        seq.thenExecute(() -> {
            h.assertTrue(GunPoses.walkSpeed(p) > 0.5F, "walk speed " + GunPoses.walkSpeed(p));
            h.assertTrue(walk[1] > walk[0], "walk position " + walk[0] + " -> " + walk[1]);
            h.assertTrue(legs[0].dot(legs[1]) < 0.999, "right leg static while walking: " + legs[0] + " " + legs[1]);
        }).thenExecute(p::discard).thenSucceed();
    }

    private static double legAngle(HumanoidRig.LocalRig rig) {
        Obb l = rig.leftLeg;
        Obb r = rig.rightLeg;
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, l.axisY().dot(r.axisY())))));
    }

    /**
     * Server rig arms on the gun motion ({@code ServerGunMotion}): a reload step stamped to the server moves the support
     * forearm off its grip; reload over => back on the grip.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void reloadMotionMovesServerArms(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        Vec3[] hold = new Vec3[1];
        double[] moved = new double[1];
        GameTestSequence seq = h.startSequence()
                // equip motion played out
                .thenIdle(40)
                .thenExecute(() -> {
                    hold[0] = HumanoidRig.compute(p).leftForearm.center();
                    ServerGunFx.action(p, GunAction.RELOAD_TACTICAL);
                });
        for (int t = 0; t < 60; t++) {
            seq = seq.thenIdle(1).thenExecute(() -> {
                Vec3 c = HumanoidRig.compute(p).leftForearm.center();
                moved[0] = Math.max(moved[0], c.distanceTo(hold[0]));
            });
        }
        seq.thenIdle(60)
                .thenExecute(() -> {
                    h.assertTrue(moved[0] > 0.1, "left forearm moved " + moved[0] + " during the reload");
                    Vec3 after = HumanoidRig.compute(p).leftForearm.center();
                    h.assertTrue(after.distanceTo(hold[0]) < 1e-3, "reload over, forearm " + after + " != " + hold[0]);
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }
}
