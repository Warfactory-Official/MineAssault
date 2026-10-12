package com.wf.mineassault.gametest;

import com.norwood.ahf.geometry.Obb;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.rig.HumanoidRig;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.MineAssault;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static com.wf.mineassault.gametest.GunGameTest.item;
import static com.wf.mineassault.gametest.StanceGameTest.req;
import static com.wf.mineassault.gametest.StanceGameTest.stander;

/**
 * Server rig = AHF pose library (TACZ player-animator clips at rest frame), no PlayerAnimator on the server.
 * Rifle = {@code mineassault:rifle_default}; test LMG = {@code mineassault:minigun} (no {@code lie*} clips =>
 * procedural PRONE); test carbine = pack set {@code matestg:spread} (arms out sideways).
 */
@GameTestHolder(MineAssault.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ThirdPersonGameTest {
    private ThirdPersonGameTest() {
    }

    /**
     * hold_upper right arm: elbow bent ({@code tools/ma.py tp-pose}: upper arm down, forearm ahead tilted up 29 deg);
     * procedural GunArmPose would yaw it 0.3 rad in.
     */
    @GameTest(template = "empty")
    public static void gunHoldArmsFromTheClip(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        try {
            HumanoidRig.LocalRig rig = HumanoidRig.compute(p);
            Vec3 arm = rig.rightForearm.axisY();
            h.assertTrue(Math.abs(arm.x) < 0.1 && arm.z > 0.8, "right forearm not hold_upper: " + arm);
            h.assertTrue(rig.rightArm.axisY().dot(arm) < 0.5, "right elbow not bent: " + rig.rightArm.axisY());
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Pack pose set: hold_upper roll +-90 => arms horizontal sideways; rifle's forward. */
    @GameTest(template = "empty")
    public static void packPoseSetDrivesTheRig(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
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
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void proneFromTheLieClip(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.NONE)), "prone"))
                .thenIdle(3)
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

    /** Server reload one-shot: {@code reload_upper} sampled by elapsed ticks moves the arms off the hold pose. */
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void reloadClipPlaysOnTheServerRig(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        Vec3[] hold = new Vec3[1];
        h.startSequence()
                .thenExecute(() -> {
                    hold[0] = HumanoidRig.compute(p).leftArm.center();
                    GunPoses.playOnce(p, GunPoses.Once.RELOAD);
                })
                .thenIdle(20)
                .thenExecute(() -> {
                    Vec3 now = HumanoidRig.compute(p).leftArm.center();
                    h.assertTrue(now.distanceTo(hold[0]) > 0.1, "left arm " + now + " still at hold " + hold[0]);
                })
                .thenIdle(40)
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
    @GameTest(template = "empty", timeoutTicks = 60)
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
}
