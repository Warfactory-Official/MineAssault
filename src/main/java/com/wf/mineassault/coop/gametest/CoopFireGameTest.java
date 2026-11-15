package com.wf.mineassault.coop.gametest;

import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.fire.gametest.FireGameTest.Shooter;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.Optional;
import com.wf.mineassault.gun.gametest.GunGameTest;
import com.wf.wflib.probe.api.ProbeActions;
import com.wf.wflib.probe.api.ProbeJobs;
import net.neoforged.neoforge.common.util.FakePlayer;
import static com.wf.mineassault.gun.gametest.GunGameTest.ap;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/** Co-op reload link under fire. */
@PrefixGameTestTemplate(false)
public final class CoopFireGameTest {
    private CoopFireGameTest() {
    }

    /**
     * Gunner fires through an assistant's co-op belt link: every shot accepted while the job runs; the link lands at
     * the bottom of what is left.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void firesWhileAssistantLinks(GameTestHelper h) {
        Shooter s = FireGameTest.shooter(h, FireGameTest.LMG);
        s.set(s.state().withMag(Optional.of(new MagRef(item(GunGameTest.BELT.toString()),
                runs(1, ball(), 60)))));
        FakePlayer mate = CoopGameTest.player(h, "ma_mate", 0.5, 0.5);
        Vec3 at = FireGameTest.lane(h, 0.5, 0.5);
        mate.moveTo(at.x, at.y, at.z, 0, 0);
        mate.getInventory().items.set(3, CoopGameTest.belt(runs(1, ap(), 100)));
        ProbeActions.performEntity(mate, s.p(), CoopReload.ACTION, 0);
        h.assertTrue(ProbeJobs.busy(mate), "link started");
        GameTestSequence seq = h.startSequence();
        for (int i = 0; i < 6; i++) {
            int k = i;
            seq.thenIdle(2);
            seq.thenExecute(() -> {
                List<Verdict> v = s.fire(k, 100 + 2L * k, FireGameTest.aim(0));
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v);
                h.assertTrue(ProbeJobs.busy(mate), "link running at shot " + k);
            });
        }
        seq.thenWaitUntil(() -> h.assertFalse(ProbeJobs.busy(mate), "link running"))
                .thenExecute(() -> {
                    MagContents c = s.state().mag().orElseThrow().contents();
                    h.assertTrue(c.equals(new MagContents(List.of(new Run(ap(), 100),
                            new Run(ball(), 54)), 2)), "linked under the fired belt: " + c);
                    h.assertTrue(mate.getInventory().items.get(3).isEmpty(), "belt left the assistant");
                    mate.discard();
                    FireGameTest.cleanUp(h, s);
                })
                .thenSucceed();
    }
}
