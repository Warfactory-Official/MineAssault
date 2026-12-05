package com.wf.mineassault.labs.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.labs.GunLabs;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;

import static com.wf.mineassault.gun.gametest.GunGameTest.ap;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;

/** A shot fired through {@code ServerFire.handle} leaves at the lab launcher's muzzle velocity, within its cone. */
@PrefixGameTestTemplate(false)
public final class GunParityGameTest {

    private GunParityGameTest() {
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void rifleBallMatchesLauncher(GameTestHelper h) {
        parity(h, ball());
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void rifleArmourPiercingMatchesLauncher(GameTestHelper h) {
        parity(h, ap());
    }

    private static void parity(GameTestHelper h, ResourceLocation round) {
        FireGameTest.Shooter s = FireGameTest.shooter(h, FireGameTest.RIFLE);
        GunDef def = MineAssault.content().guns().get(FireGameTest.RIFLE);
        GunLabs.Launch want = GunLabs.launch(def, round);
        s.set(s.state().withMag(Optional.of(FireGameTest.stanag(new MagContents(List.of(new Run(round, 3)), 1))))
                .withChamber(Optional.of(round), Bolt.READY));
        FireGameTest.face(s.p(), FireGameTest.lane(h, 1.5, 3.0).add(0, 1.0, 0));
        s.fire(0, 100, FireGameTest.aim(0));
        long key = s.acks().getFirst().roundKeys()[0];
        Vec3 v = Rounds.velocity(h.getLevel(), key);
        double mps = v.length() * 20.0;
        FireGameTest.cleanUp(h, s);
        h.assertTrue(Math.abs(mps - want.muzzleVelocity()) <= 1.0e-3 * want.muzzleVelocity(),
                "muzzle " + mps + " live, " + want.muzzleVelocity() + " lab");
        h.assertTrue(Math.abs(want.damageScale() - def.damageFactor()) < 1.0e-6 || want.damageScale() == 0,
                "damage scale " + want.damageScale() + " vs gun factor " + def.damageFactor());
        h.succeed();
    }
}
