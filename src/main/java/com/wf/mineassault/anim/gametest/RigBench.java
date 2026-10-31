package com.wf.mineassault.anim.gametest;

import com.mojang.logging.LogUtils;
import com.norwood.ahf.pose.GunPoses;
import com.norwood.ahf.rig.HumanoidRig;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.stance.gametest.StanceGameTest.stander;

/** Server rig cost per {@code HumanoidRig.compute} (history capture + live hit queries), ns; logged, not asserted. */
@PrefixGameTestTemplate(false)
public final class RigBench {
    private static final Logger LOG = LogUtils.getLogger();
    static final int WARM = 20_000;
    static final int RUNS = 100_000;

    private RigBench() {
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", required = false, batch = "ma_bench", timeoutTicks = 400)
    public static void serverRigCost(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        Vec3 start = p.position();
        long[] ns = new long[5];
        GameTestSequence seq = h.startSequence();
        seq.thenExecute(() -> ns[0] = time(p));
        for (int i = 1; i <= 10; i++) {
            int k = i;
            seq.thenExecute(() -> p.setPos(start.x, start.y, start.z + 0.2 * k)).thenIdle(1);
        }
        seq.thenExecute(() -> {
            ns[1] = time(p);
            GunPoses.playOnce(p, GunPoses.Once.FIRE);
            ns[2] = time(p);
            ServerGunFx.action(p, GunAction.RELOAD_TACTICAL);
            ns[3] = time(p);
            p.setInvisible(true);
            ns[4] = time(p);
            LOG.info("MA bench server rig ns/call: hold {} walk {} walk+fire {} reload {} no hand targets {}", ns[0],
                    ns[1], ns[2], ns[3], ns[4]);
        }).thenExecute(p::discard).thenSucceed();
    }

    private static long time(FakePlayer p) {
        double sink = 0;
        for (int i = 0; i < WARM; i++) {
            sink += HumanoidRig.compute(p).head.center().y;
        }
        long t0 = System.nanoTime();
        for (int i = 0; i < RUNS; i++) {
            sink += HumanoidRig.compute(p).head.center().y;
        }
        long per = (System.nanoTime() - t0) / RUNS;
        if (sink == 42) {
            LOG.info("unreachable");
        }
        return per;
    }
}
