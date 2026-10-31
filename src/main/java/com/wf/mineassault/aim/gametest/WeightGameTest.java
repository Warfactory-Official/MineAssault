package com.wf.mineassault.aim.gametest;

import com.warfactory.ultimateweight.api.WeightCompatRegistry;
import com.warfactory.ultimateweight.v1211.WeightViews1211;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.WFWeightCompat;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.wflib.magazine.api.Run;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.gun.gametest.GunGameTest.ap;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;

/** Needs wfweight on the run classpath (localRuntime). Masses: rifle 3.1, red_dot 0.2, stanag 0.13, r556 0.012. */
@PrefixGameTestTemplate(false)
public final class WeightGameTest {
    private WeightGameTest() {
    }

    static void near(GameTestHelper h, double got, double want, String what) {
        h.assertTrue(Math.abs(got - want) < 1e-6, what + ": " + got + " != " + want);
    }

    /** {@code wflib:5.56x45} carried mass per cartridge. */
    static final double CART = 0.0123F;

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void providerWeighsContents(GameTestHelper h) {
        PackGameTest.testContent(h);
        h.assertTrue(WeightCompatRegistry.providers().stream().anyMatch(p -> p instanceof WFWeightCompat),
                "provider registered");
        near(h, WeightViews1211.weightOf(AmmoItems.stack(ball(), 10)), 10 * CART, "10 rounds: calibre mass");
        near(h, WeightViews1211.weightOf(new ItemStack(item("matest:red_dot"))), 0.2, "attachment");

        ItemStack mag = new MagRef(item("matest:stanag"), new MagContents(
                List.of(new Run(ball(), 20), new Run(ap(), 10)), 1)).toStack();
        near(h, WeightViews1211.weightOf(mag), 0.13 + 30 * CART, "mag: every 5.56 variant weighs the calibre's");

        ItemStack gun = new ItemStack(item("matestg:rifle"));
        near(h, WeightViews1211.weightOf(gun), 3.3, "empty gun + default sight");
        Guns.set(gun, Guns.state(gun).withMag(Optional.of(new MagRef(item("matest:stanag"),
                new MagContents(List.of(new Run(ball(), 29)), 1)))).withChamber(Optional.of(ball()), Bolt.READY));
        near(h, WeightViews1211.weightOf(gun), 3.3 + 0.13 + 30 * CART, "loaded gun");
        Guns.consumeNextRound(gun);
        near(h, WeightViews1211.weightOf(gun), 3.3 + 0.13 + 29 * CART, "one round fired");

        ItemStack belt = new MagRef(item(GunGameTest.BELT.toString()), new MagContents(
                List.of(new Run(ap(), 100)), 1)).toStack();
        near(h, WeightViews1211.weightOf(belt), 0.36 + 100 * CART, "belt: links + rounds");
        ItemStack lmg = new ItemStack(item(GunGameTest.LMG.toString()));
        double bare = WeightViews1211.weightOf(lmg);
        Guns.set(lmg, Guns.state(lmg).withMag(Optional.of(new MagRef(item(GunGameTest.BELT.toString()),
                new MagContents(List.of(new Run(ap(), 100), new Run(ball(), 50)), 2)))));
        near(h, WeightViews1211.weightOf(lmg), bare + 150 * (0.0036 + CART), "linked belt on the gun");
        Guns.consumeNextRound(lmg);
        near(h, WeightViews1211.weightOf(lmg), bare + 149 * (0.0036 + CART), "spent link falls off with its round");
        h.succeed();
    }
}
