package com.wf.mineassault.coop.gametest;

import com.wf.mineassault.gun.Durability;
import com.wf.mineassault.fire.ShotRules;
import com.wf.ahf.stance.Posture;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.CoopBarrel;
import com.wf.mineassault.fire.CookOff;
import com.wf.mineassault.fire.ServerFire.Verdict;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.Run;
import com.wf.wflib.probe.api.ProbeActions;
import com.wf.wflib.probe.api.ProbeJobs;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.fire.gametest.FireGameTest.Shooter;
import static com.wf.mineassault.fire.gametest.FireGameTest.aim;
import static com.wf.mineassault.fire.gametest.FireGameTest.cleanUp;
import static com.wf.mineassault.fire.gametest.FireGameTest.lane;
import static com.wf.mineassault.fire.gametest.FireGameTest.shooter;
import static com.wf.mineassault.fire.gametest.FireGameTest.stanag;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/** Barrel heat, jams, self / co-op barrel change, cook-off on the server path ({@code matestg:lmg} quick-change). */
@PrefixGameTestTemplate(false)
public final class BarrelGameTest {
    private static final ResourceLocation LMG = GunGameTest.LMG;
    private static final ResourceLocation RIFLE = GunGameTest.RIFLE;
    private static final ResourceLocation TYPE = ResourceLocation.parse("matestg:lmg");

    private BarrelGameTest() {
    }

    private static GunDef def(Shooter s) {
        return ((GunItem) s.p().getMainHandItem().getItem()).def();
    }

    private static void belt(Shooter s, int rounds) {
        s.set(s.state().withMag(Optional.of(new MagRef(item(GunGameTest.BELT.toString()), runs(1, ball(), rounds)))));
    }

    private static long now(GameTestHelper h) {
        return h.getLevel().getGameTime();
    }

    /** 600 degC => the spread ramp's full value on top of the cold cone. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void hotBarrelWidensTheCone(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        GunDef def = def(s);
        long now = now(h);
        float cold = ShotRules.cone(def, s.state(), null, Posture.STAND, 0, false, 0, now, Durability.on());
        float hot = ShotRules.cone(def, s.state().withBarrel(new BarrelState(600, now, 0)), null, Posture.STAND, 0,
                false, 0, now, Durability.on());
        h.assertTrue(Math.abs(hot - cold - def.barrel().spread().value()) < 1e-4, "cold " + cold + " hot " + hot);
        float worn = ShotRules.cone(def, s.state().withBarrel(new BarrelState(20, now, 1)), null, Posture.STAND, 0,
                false, 0, now, Durability.on());
        h.assertTrue(Math.abs(worn - cold - def.barrel().wear().spread()) < 1e-4, "worn " + worn);
        cleanUp(h, s);
        h.succeed();
    }

    /** Accepted shots heat by {@code perShot} each (cooling over a few ticks negligible). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void firingHeatsTheBarrel(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        belt(s, 60);
        GameTestSequence seq = h.startSequence();
        for (int i = 0; i < 8; i++) {
            int k = i;
            seq.thenIdle(2).thenExecute(() -> {
                List<Verdict> v = s.fire(k, 100 + 2L * k, aim(0));
                h.assertTrue(v.equals(List.of(Verdict.FIRED)), "shot " + k + ": " + v);
            });
        }
        seq.thenExecute(() -> {
            float t = s.state().barrel().at(def(s).barrel(), now(h)).temp();
            float want = BarrelState.AMBIENT + 8 * def(s).barrel().perShot();
            h.assertTrue(t > want - 1 && t <= want, "temp " + t + " want ~" + want);
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Jammed => fire refused; reload runs unjam (charge fallback time); open bolt loses the top round. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 120)
    public static void jamRefusesUntilReloadClears(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        belt(s, 10);
        s.set(s.state().withChamber(Optional.empty(), Bolt.JAMMED));
        long t0 = now(h);
        List<Verdict> v = s.fire(0, 100, aim(0));
        h.assertTrue(v.equals(List.of(Verdict.JAMMED)), "jammed: " + v);
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.RELOAD, -1) == GunActions.Result.STARTED, "unjam");
        int ticks = ActionTimes.ticks(def(s), GunActions.UNJAM);
        h.startSequence().thenIdle(ticks + 1).thenExecute(() -> {
            h.assertTrue(s.state().bolt() == Bolt.READY && s.left() == 9, "cleared, " + s.left() + " left");
            List<Verdict> w = s.fire(1, 100 + now(h) - t0, aim(0));
            h.assertTrue(w.equals(List.of(Verdict.FIRED)), "fires again: " + w);
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Hot barrel at the jam ramp's top: ~chance x 2000 seeded shots jam; a jammed state never fires. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void heatJamsAtTheRampChance(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        belt(s, 60);
        GunDef def = def(s);
        long now = now(h);
        int jams = 0;
        for (long seed = 0; seed < 2000; seed++) {
            GunLogic.Shot sh = GunLogic.fire(def, s.state().withBarrel(new BarrelState(def.barrel().max(), now, 0)),
                    now, seed, true);
            if (sh.after().bolt() == Bolt.JAMMED) {
                jams++;
                h.assertTrue(GunLogic.consume(def, sh.after()) == null, "jammed fired");
            }
        }
        float p = def.barrel().jam().ramp().value();
        h.assertTrue(jams > 2000 * p * 0.5 && jams < 2000 * p * 1.5, "jams " + jams + " of 2000 at p " + p);
        cleanUp(h, s);
        h.succeed();
    }

    /** Own spare: after {@code swap.self} the gun is cold, the spare holds the old barrel's heat. No spare => refused. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void selfBarrelChange(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        GunDef def = def(s);
        s.set(s.state().withBarrel(new BarrelState(500, now(h), 0.2F)));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.BARREL, -1) == GunActions.Result.REFUSED, "no spare");
        s.p().getInventory().items.set(5, Barrels.spare(TYPE, BarrelState.NEW));
        h.assertTrue(GunActions.start(s.p(), GunActions.Kind.BARREL, -1) == GunActions.Result.STARTED, "started");
        h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.BUSY)), "no fire mid-change");
        h.startSequence().thenIdle(def.barrel().swap().selfTicks() + 1).thenExecute(() -> {
            BarrelState gun = s.state().barrel().at(def.barrel(), now(h));
            BarrelState spare = Barrels.spareOf(s.p().getInventory().items.get(5)).state().at(def.barrel(), now(h));
            h.assertTrue(gun.temp() < 21 && gun.wear() == 0, "gun " + gun);
            h.assertTrue(spare.temp() > 400 && spare.wear() >= 0.2F, "spare " + spare);
            cleanUp(h, s);
        }).thenSucceed();
    }

    /** Assistant's spare, {@code swap.coop} < {@code swap.self}; the gunner cannot fire meanwhile. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 200)
    public static void coopBarrelChangeIsFaster(GameTestHelper h) {
        Shooter s = shooter(h, LMG);
        GunDef def = def(s);
        belt(s, 20);
        h.assertTrue(def.barrel().swap().coopTicks() < def.barrel().swap().selfTicks(), "coop faster");
        s.set(s.state().withBarrel(new BarrelState(500, now(h), 0)));
        FakePlayer mate = CoopGameTest.player(h, "ma_mate", 0.5, 0.5);
        Vec3 at = lane(h, 0.5, 0.5);
        mate.moveTo(at.x, at.y, at.z, 0, 0);
        ProbeActions.performEntity(mate, s.p(), CoopBarrel.ACTION, 0);
        h.assertFalse(ProbeJobs.busy(mate), "no spare => refused");
        mate.getInventory().items.set(3, Barrels.spare(TYPE, BarrelState.NEW));
        ProbeActions.performEntity(mate, s.p(), CoopBarrel.ACTION, 0);
        h.assertTrue(ProbeJobs.busy(mate), "change started");
        long start = now(h);
        h.assertTrue(s.fire(0, 100, aim(0)).equals(List.of(Verdict.BUSY)), "gunner held");
        h.startSequence().thenWaitUntil(() -> h.assertFalse(ProbeJobs.busy(mate), "change running"))
                .thenExecute(() -> {
                    long took = now(h) - start;
                    h.assertTrue(took <= def.barrel().swap().coopTicks() + 2, "took " + took);
                    h.assertTrue(s.state().barrel().at(def.barrel(), now(h)).temp() < 21, "gun cold");
                    ItemStack spare = mate.getInventory().items.get(3);
                    h.assertTrue(Barrels.spareOf(spare).state().at(def.barrel(), now(h)).temp() > 400,
                            "hot barrel to the assistant");
                    List<Verdict> w = s.fire(1, 100 + now(h) - start, aim(0));
                    h.assertTrue(w.equals(List.of(Verdict.FIRED)), "fires after: " + w);
                    mate.discard();
                    cleanUp(h, s);
                }).thenSucceed();
    }

    /** Closed bolt, chambered, hot, idle => armed; firing spends the chamber. Open bolt never armed. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void cookOffFiresTheChamberedRound(GameTestHelper h) {
        Shooter s = shooter(h, RIFLE);
        long now = now(h);
        s.set(s.state().withMag(Optional.of(stanag(new MagContents(List.of(new Run(ball(), 5)), 1))))
                .withChamber(Optional.of(ball()), Bolt.READY).withBarrel(new BarrelState(600, now - 20, 0)));
        h.assertTrue(CookOff.armed(s.p(), now) && CookOff.rate(s.p(), now) > 0, "armed");
        int left = s.left();
        CookOff.fire(s.p(), now);
        h.assertTrue(s.left() == left - 1, "round spent: " + left + " -> " + s.left());
        s.set(s.state().withBarrel(new BarrelState(600, now, 0)));
        h.assertFalse(CookOff.armed(s.p(), now), "just fired => not idle");
        Shooter l = shooter(h, LMG);
        belt(l, 10);
        l.set(l.state().withBarrel(new BarrelState(700, now - 40, 0)));
        h.assertFalse(CookOff.armed(l.p(), now), "open bolt");
        cleanUp(h, l);
        cleanUp(h, s);
        h.succeed();
    }
}
