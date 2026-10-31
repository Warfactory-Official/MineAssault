package com.wf.mineassault.stance.gametest;

import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.fire.gametest.FireGameTest.Shooter;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.MineAssault;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Stance rules driven through the fire test shooter. */
@PrefixGameTestTemplate(false)
public final class StanceFireGameTest {
    private StanceFireGameTest() {
    }

    /**
     * Prone + bipod, then stand keeping BIPOD (rest unchanged => no support check on the request): the server drops
     * the unsupported rest after {@code ADS_JITTER_TICKS}, not when the client asks.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void unsupportedBipodIsDropped(GameTestHelper h) {
        Shooter s = FireGameTest.player(h, FireGameTest.LMG, h.absoluteVec(new Vec3(1.5, 2, 1.5)));
        s.p().setOnGround(true);
        h.startSequence()
                .thenExecute(() -> h.assertTrue(AhfStance.request(s.p(), new StanceRequest(Posture.PRONE, 0, 0, 0, Rest.BIPOD,
                        false, 0, 0)), "prone bipod"))
                .thenIdle(12)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.get(s.p()).rest() == Rest.BIPOD, "bipod while prone");
                    h.assertTrue(AhfStance.request(s.p(), new StanceRequest(Posture.STAND, 0, 0, 0, Rest.BIPOD, false, 0, 0)),
                            "stand, bipod kept");
                })
                .thenIdle(1)
                .thenExecute(() -> h.assertTrue(AhfStance.get(s.p()).rest() == Rest.BIPOD, "grace: owner's own downgrade"))
                .thenIdle(5)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(AhfStance.get(s.p()).rest() == Rest.NONE,
                                "standing, no wall: rest " + AhfStance.get(s.p()).rest());
                    } finally {
                        FireGameTest.cleanUp(h, s);
                    }
                })
                .thenSucceed();
    }
}
