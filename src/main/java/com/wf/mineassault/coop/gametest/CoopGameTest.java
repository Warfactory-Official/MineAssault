package com.wf.mineassault.coop.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.mineassault.gun.MagRef;
import com.wf.wflib.magazine.api.Run;
import com.wf.mineassault.gun.GunActionResult;
import com.wf.mineassault.fx.GunEvent;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.wflib.probe.api.ProbeActions;
import com.wf.wflib.probe.api.ProbeJobs;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;

import static com.wf.mineassault.gun.gametest.GunGameTest.ap;
import static com.wf.mineassault.gun.gametest.GunGameTest.ball;
import static com.wf.mineassault.gun.gametest.GunGameTest.item;
import static com.wf.mineassault.gun.gametest.GunGameTest.runs;

/** Co-op reload through WFLib's timed probe action; jobs tick on the server tick. */
@PrefixGameTestTemplate(false)
public final class CoopGameTest {
    /** beltLink fallback 2 s. */
    static final int LINK_TICKS = 40;
    /** Launcher round 1.5 s. */
    static final int LOAD_TICKS = 30;

    private CoopGameTest() {
    }

    /** Hurtable (both FakePlayer invulnerability gates opened), in the level at {@code x, z}. */
    public static FakePlayer player(GameTestHelper h, String name, double x, double z) {
        PackGameTest.testContent(h);
        FakePlayer p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), name)) {
            @Override
            public boolean isInvulnerableTo(DamageSource source) {
                return false;
            }
        };
        ObfuscationReflectionHelper.setPrivateValue(ServerPlayer.class, p, 0, "spawnInvulnerableTime");
        p.setGameMode(GameType.SURVIVAL);
        Vec3 at = h.absoluteVec(new Vec3(x, 2, z));
        p.moveTo(at.x, at.y, at.z, 0, 0);
        p.getInventory().clearContent();
        p.getInventory().selected = 0;
        h.getLevel().addFreshEntity(p);
        return p;
    }

    static FakePlayer gunner(GameTestHelper h, ResourceLocation gun) {
        FakePlayer g = player(h, "ma_gunner", 1.5, 1.5);
        g.getInventory().items.set(0, new ItemStack(item(gun.toString())));
        return g;
    }

    public static ItemStack belt(MagContents c) {
        return new MagRef(item(GunGameTest.BELT.toString()), c).toStack();
    }

    /** Assistant's belt goes in at the bottom of the gunner's; links 2; the belt item leaves the assistant. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 150)
    public static void beltLinkViaCoopAction(GameTestHelper h) {
        FakePlayer gunner = gunner(h, GunGameTest.LMG);
        FakePlayer mate = player(h, "ma_mate", 0.5, 0.5);
        Guns.set(gunner.getMainHandItem(), Guns.state(gunner.getMainHandItem()).withMag(Optional.of(
                new MagRef(item(GunGameTest.BELT.toString()), runs(1, ball(), 60)))));
        ProbeActions.performEntity(mate, gunner, CoopReload.ACTION, 0);
        h.assertFalse(ProbeJobs.busy(mate), "no belt => refused");
        mate.getInventory().items.set(3, belt(runs(1, ap(), 100)));
        ProbeActions.performEntity(mate, gunner, CoopReload.ACTION, 0);
        h.assertTrue(ProbeJobs.busy(mate), "link started");
        h.startSequence()
                .thenIdle(LINK_TICKS - 5)
                .thenExecute(() -> h.assertTrue(Guns.state(gunner.getMainHandItem()).mag().orElseThrow().contents()
                        .links() == 1, "linked early"))
                .thenIdle(7)
                .thenExecute(() -> {
                    MagContents c = Guns.state(gunner.getMainHandItem()).mag().orElseThrow().contents();
                    h.assertTrue(c.equals(new MagContents(List.of(new Run(ap(), 100), new Run(ball(), 60)), 2)),
                            "linked " + c);
                    h.assertTrue(mate.getInventory().items.get(3).isEmpty(), "belt left the assistant");
                    h.assertFalse(ProbeJobs.busy(mate), "job done");
                    mate.getInventory().items.set(3, belt(runs(1, ap(), 100)));
                    mate.getInventory().items.set(4, belt(runs(1, ap(), 100)));
                    ProbeActions.performEntity(mate, gunner, CoopReload.ACTION, 0);
                    h.assertTrue(ProbeJobs.busy(mate), "second link started (2 live + 1 <= 3)");
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    gunner.hurt(h.getLevel().damageSources().generic(), 1);
                    h.assertFalse(ProbeJobs.busy(mate), "gunner hurt => cancelled");
                })
                .thenIdle(LINK_TICKS)
                .thenExecute(() -> {
                    h.assertTrue(Guns.state(gunner.getMainHandItem()).mag().orElseThrow().contents().links() == 2,
                            "cancelled link applied nothing");
                    h.assertFalse(mate.getInventory().items.get(3).isEmpty(), "belt kept");
                    gunner.discard();
                    mate.discard();
                })
                .thenSucceed();
    }

    /**
     * Link start => the gunner's own client gets {@code BELT_LINK} (it sent no command to predict from); link cancelled
     * => {@code CANCELLED}, its clip stops.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 20)
    public static void beltLinkClipReachesTheGunner(GameTestHelper h) {
        FireGameTest.Shooter gunner = FireGameTest.player(h, GunGameTest.LMG, h.absoluteVec(new Vec3(1.5, 2, 1.5)));
        FakePlayer mate = player(h, "ma_mate", 0.5, 0.5);
        Guns.set(gunner.p().getMainHandItem(), Guns.state(gunner.p().getMainHandItem()).withMag(Optional.of(
                new MagRef(item(GunGameTest.BELT.toString()), runs(1, ball(), 60)))));
        mate.getInventory().items.set(3, belt(runs(1, ap(), 100)));
        ProbeActions.performEntity(mate, gunner.p(), CoopReload.ACTION, 0);
        Runnable done = () -> {
            FireGameTest.cleanUp(h, gunner);
            mate.discard();
        };
        try {
            h.assertTrue(ProbeJobs.busy(mate), "link started");
            h.assertTrue(gunner.sent().stream().anyMatch(c -> c instanceof GunEvent e && e.entity() == gunner.p().getId()
                    && e.action() == GunAction.BELT_LINK), "gunner told " + gunner.sent());
            h.assertFalse(cancelled(gunner), "not cancelled while running");
        } catch (RuntimeException e) {
            ProbeJobs.cancelOn(gunner.p(), ProbeJobs.Reason.TARGET_HURT);
            done.run();
            throw e;
        }
        ProbeJobs.cancelOn(gunner.p(), ProbeJobs.Reason.TARGET_HURT);
        h.startSequence()
                .thenIdle(2)
                .thenExecute(() -> {
                    try {
                        h.assertTrue(cancelled(gunner), "gunner clip cancelled " + gunner.sent());
                    } finally {
                        done.run();
                    }
                })
                .thenSucceed();
    }

    private static boolean cancelled(FireGameTest.Shooter gunner) {
        return gunner.sent().stream().anyMatch(c -> c instanceof GunActionResult r
                && r.result() == GunActions.Result.CANCELLED);
    }

    /** Fired-out launcher (chamber empty, bolt spent): the assistant's round goes in and is chambered. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 80)
    public static void launcherLoadViaCoopAction(GameTestHelper h) {
        FakePlayer gunner = gunner(h, ResourceLocation.parse("matestg:launcher"));
        FakePlayer mate = player(h, "ma_mate", 0.5, 0.5);
        ResourceLocation grenade = GunGameTest.rl("matest:r40mm");
        Guns.set(gunner.getMainHandItem(), Guns.state(gunner.getMainHandItem()).withChamber(Optional.empty(),
                Bolt.SPENT));
        mate.getInventory().items.set(2, AmmoItems.stack(grenade, 2));
        ProbeActions.performEntity(mate, gunner, CoopReload.ACTION, 0);
        h.assertTrue(ProbeJobs.busy(mate), "load started");
        h.startSequence()
                .thenIdle(LOAD_TICKS + 2)
                .thenExecute(() -> {
                    GunState s = Guns.state(gunner.getMainHandItem());
                    h.assertTrue(s.chamber().equals(Optional.of(grenade)) && s.bolt() == Bolt.READY,
                            "chambered " + s);
                    h.assertTrue(s.internal().isEmpty(), "tube empty");
                    h.assertTrue(mate.getInventory().items.get(2).getCount() == 1, "one round taken");
                    gunner.discard();
                    mate.discard();
                })
                .thenSucceed();
    }
}
