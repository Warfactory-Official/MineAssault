package com.wf.mineassault.grenade.gametest;

import com.wf.ahf.hook.AhfHooks;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.gametest.CoopGameTest;
import com.wf.mineassault.grenade.*;
import com.wf.mineassault.grenade.GrenadeHandling.Command;
import com.wf.mineassault.grenade.GrenadeHandling.State;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.wflib.grenade.api.ChargeSpec;
import com.wf.wflib.grenade.api.ThrownCharge;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.wf.mineassault.gun.gametest.GunGameTest.item;

/** Hand state machine on the server. FakePlayers never tick: the player tick is driven by hand. */
@PrefixGameTestTemplate(false)
public final class GrenadeGameTest {
    static final String SMOKE = "matest:grenade_smoke";

    private GrenadeGameTest() {
    }

    private static FakePlayer thrower(GameTestHelper h, String grenade, int count) {
        FakePlayer p = CoopGameTest.player(h, "ma_thrower", 1.5, 1.5);
        p.getInventory().items.set(0, new ItemStack(item(grenade), count));
        return p;
    }

    private static List<ThrownCharge> charges(GameTestHelper h, FakePlayer p) {
        return h.getLevel().getEntitiesOfClass(ThrownCharge.class, new AABB(p.blockPosition()).inflate(6));
    }

    private static void tick(FakePlayer p) {
        GrenadeHandling.onPlayerTick(new PlayerTickEvent.Post(p));
    }

    /** LMB path: pin out, throw => one live charge (pin + spoon gone), one fewer in hand. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void pullAndThrowLaunchesALiveCharge(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 2);
        GrenadeHandling.command(p, Command.PULL_PIN);
        State primed = GrenadeHandling.state(p);
        GrenadeHandling.command(p, Command.THROW);
        List<ThrownCharge> thrown = charges(h, p);
        h.assertTrue(primed == State.PRIMED, "after pull: " + primed);
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "after throw: " + GrenadeHandling.state(p));
        h.assertTrue(thrown.size() == 1, "charges " + thrown.size());
        h.assertTrue(thrown.getFirst().look().has(GrenadeContent.GRENADE_LIVE.get()), "look not live");
        h.assertTrue(thrown.getFirst().phase() == ThrownCharge.Phase.LIVE, "phase " + thrown.getFirst().phase());
        h.assertTrue(p.getMainHandItem().getCount() == 1, "left in hand " + p.getMainHandItem().getCount());
        thrown.forEach(ThrownCharge::discard);
        p.discard();
        h.succeed();
    }

    /** Body: cocked pull => aim; last grenade thrown => set kept (empty hand) for the throw clip, then dropped. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 60)
    public static void theBodyFollowsTheHand(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 1);
        GrenadeHandling.command(p, Command.PULL_PIN_COCKED);
        h.assertTrue(AhfHooks.poseSet(p) == GrenadePoses.SET, "set " + AhfHooks.poseSet(p));
        h.assertTrue(AhfHooks.gunAimProgress(p) == 1, "cocked aim " + AhfHooks.gunAimProgress(p));
        GrenadeHandling.command(p, Command.THROW);
        h.assertTrue(p.getMainHandItem().isEmpty(), "hand " + p.getMainHandItem());
        h.assertTrue(AhfHooks.poseSet(p) == GrenadePoses.SET, "set after the last " + AhfHooks.poseSet(p));
        h.assertTrue(AhfHooks.gunAimProgress(p) == 0, "aim after the throw " + AhfHooks.gunAimProgress(p));
        h.runAfterDelay(GrenadePoses.THROW_HOLD_TICKS + 1, () -> {
            h.assertTrue(AhfHooks.poseSet(p) == null, "set kept " + AhfHooks.poseSet(p));
            charges(h, p).forEach(ThrownCharge::discard);
            p.discard();
            h.succeed();
        });
    }

    /** Thrower's client-reported run adds to the throw; its vertical part only airborne. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void aThrowCarriesTheThrowersRun(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 2);
        Vec3 run = new Vec3(0.3, 0.4, 0);
        p.setKnownMovement(run);
        p.setOnGround(true);
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.THROW);
        Vec3 ground = charges(h, p).getFirst().getDeltaMovement();
        charges(h, p).forEach(ThrownCharge::discard);
        p.getCooldowns().removeCooldown(p.getMainHandItem().getItem());
        p.setOnGround(false);
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.THROW);
        Vec3 air = charges(h, p).getFirst().getDeltaMovement();
        Vec3 aim = p.getLookAngle().scale(((GrenadeItem) item(SMOKE).value()).def().throwSpeed());
        h.assertTrue(ground.distanceTo(aim.add(run.x, 0, run.z)) < 1e-6, "ground " + ground + ", aim " + aim);
        h.assertTrue(air.distanceTo(aim.add(run)) < 1e-6, "air " + air + ", aim " + aim);
        charges(h, p).forEach(ThrownCharge::discard);
        p.discard();
        h.succeed();
    }

    /** RMB path: pin out then back in => idle, nothing thrown, nothing spent. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void aPinPutBackSpendsNothing(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 2);
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.REPIN);
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "state " + GrenadeHandling.state(p));
        h.assertTrue(charges(h, p).isEmpty(), "thrown " + charges(h, p).size());
        h.assertTrue(p.getMainHandItem().getCount() == 2, "in hand " + p.getMainHandItem().getCount());
        p.discard();
        h.succeed();
    }

    /**
     * Spoon off in the hand and held past the fuse: goes off at the hand (smoke: the reacting shell stays to be
     * found; self-damage is the server's PvP rule, frag on a body is WFLib's {@code aCookedChargeGoesOffInTheHand}).
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void aCookedGrenadeHeldTooLongGoesOffInTheHand(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 1);
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.RELEASE_SPOON);
        h.assertTrue(GrenadeHandling.state(p) == State.COOKING, "state " + GrenadeHandling.state(p));
        h.runAfterDelay(25, () -> {
            tick(p);
            List<ThrownCharge> off = charges(h, p);
            h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "still " + GrenadeHandling.state(p));
            h.assertTrue(off.size() == 1 && off.getFirst().phase() == ThrownCharge.Phase.REACTING
                    && off.getFirst().position().distanceTo(p.getEyePosition()) < 1.5, "in-hand charge " + off);
            h.assertTrue(p.getMainHandItem().isEmpty(), "grenade still in hand");
            off.forEach(ThrownCharge::discard);
            p.discard();
            h.succeed();
        });
    }

    private static final String TIMED = "matest:grenade_timed";
    private static final int ARM_TICKS = 6;
    /** Per holder: ticks reported by {@link LiveGrenade#arming}, then -1 per launch. */
    private static final Map<UUID, List<Integer>> ARMING = new ConcurrentHashMap<>();

    private static FakePlayer timed(GameTestHelper h, int count) {
        LiveGrenade.register(((GrenadeItem) item(TIMED).value()).def().warhead(), new LiveGrenade() {
            @Override
            public int fuseTicks(ItemStack stack) {
                return 40;
            }

            @Override
            public double throwSpeed(ItemStack stack) {
                return 1;
            }

            @Override
            public int armTicks(ItemStack stack) {
                return ARM_TICKS;
            }

            @Override
            public void arming(ServerPlayer holder, ItemStack stack, int tick) {
                ARMING.get(holder.getUUID()).add(tick);
            }

            @Override
            public void launch(ServerPlayer thrower, ItemStack look, Vec3 pos, Vec3 velocity, int cooked) {
                ARMING.get(thrower.getUUID()).add(-1);
            }
        });
        FakePlayer p = thrower(h, TIMED, count);
        ARMING.put(p.getUUID(), new ArrayList<>());
        return p;
    }

    /** Held to the end => every tick reported once, no throw before, no re-pin after. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void aTimedGrenadeArmsBeforeItCanBeThrown(GameTestHelper h) {
        FakePlayer p = timed(h, 2);
        List<Integer> seen = ARMING.get(p.getUUID());
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.THROW);
        h.assertTrue(GrenadeHandling.state(p) == State.ARMING, "thrown early: " + GrenadeHandling.state(p));
        h.startSequence()
                .thenExecuteFor(ARM_TICKS + 1, () -> tick(p))
                .thenExecute(() -> {
                    h.assertTrue(seen.equals(List.of(0, 1, 2, 3, 4, 5, 6)), "reported " + seen);
                    GrenadeHandling.command(p, Command.REPIN);
                    h.assertTrue(GrenadeHandling.state(p) == State.COOKING, "armed: " + GrenadeHandling.state(p));
                    GrenadeHandling.command(p, Command.THROW);
                    h.assertTrue(seen.getLast() == -1 && p.getMainHandItem().getCount() == 1,
                            "launch " + seen + ", left " + p.getMainHandItem().getCount());
                    p.discard();
                })
                .thenSucceed();
    }

    /** Let go, switched away or killed while arming => nothing launched, nothing spent. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void stoppedArmingSpendsNothing(GameTestHelper h) {
        FakePlayer p = timed(h, 2);
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.REPIN);
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "let go: " + GrenadeHandling.state(p));
        GrenadeHandling.command(p, Command.PULL_PIN);
        p.getInventory().selected = 1;
        tick(p);
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "switched: " + GrenadeHandling.state(p));
        p.getInventory().selected = 0;
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.onDeath(new LivingDeathEvent(p, p.damageSources().generic()));
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE, "killed: " + GrenadeHandling.state(p));
        h.assertTrue(ARMING.get(p.getUUID()).equals(List.of(0, 0, 0)) && p.getMainHandItem().getCount() == 2,
                "reported " + ARMING.get(p.getUUID()) + ", left " + p.getMainHandItem().getCount());
        p.discard();
        h.succeed();
    }

    /** Pin out + hotbar switch => re-pinned; spoon off + switch => dropped live. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void switchingAwayRepinsOrDropsLive(GameTestHelper h) {
        FakePlayer p = thrower(h, SMOKE, 3);
        GrenadeHandling.command(p, Command.PULL_PIN);
        p.getInventory().selected = 1;
        tick(p);
        h.assertTrue(GrenadeHandling.state(p) == State.IDLE && charges(h, p).isEmpty(), "primed switch: "
                + GrenadeHandling.state(p) + ", " + charges(h, p).size() + " thrown");
        p.getInventory().selected = 0;
        GrenadeHandling.command(p, Command.PULL_PIN);
        GrenadeHandling.command(p, Command.RELEASE_SPOON);
        p.getInventory().selected = 1;
        tick(p);
        List<ThrownCharge> dropped = charges(h, p);
        h.assertTrue(dropped.size() == 1 && dropped.getFirst().fuse() < 20 + 1, "cooking switch: "
                + dropped.size() + " dropped");
        h.assertTrue(p.getInventory().getItem(0).getCount() == 2, "left " + p.getInventory().getItem(0).getCount());
        dropped.forEach(ThrownCharge::discard);
        p.discard();
        h.succeed();
    }

    /** M84: a mob in sight is held NoAI for the stun, then freed; one behind a wall is untouched. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = Stun.FLASHBANG_TICKS + 40)
    public static void flashbangStunsMobsInSightForFiveSeconds(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos o = h.absolutePos(BlockPos.ZERO).above(150); // clear of the test borders
        for (BlockPos p : BlockPos.betweenClosed(o.offset(-4, -1, -2), o.offset(4, -1, 2))) {
            level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
        }
        for (BlockPos p : BlockPos.betweenClosed(o.offset(-2, 0, -1), o.offset(-2, 2, 1))) {
            level.setBlockAndUpdate(p, Blocks.OBSIDIAN.defaultBlockState());
        }
        Vec3 at = Vec3.atBottomCenterOf(o);
        Husk seen = husk(level, at.add(3, 0, 0));
        Husk hidden = husk(level, at.add(-3, 0, 0));
        ThrownCharge c = ThrownCharge.create(level, at.add(0, 0.2, 0), Vec3.ZERO, ItemStack.EMPTY,
                new ChargeSpec(Stun.FLASHBANG, 1, 0.3f, false, false, 0, 0, 0.8f), 1, null);
        level.addFreshEntity(c);
        c.tick();
        h.assertTrue(seen.isNoAi() && Stun.stunned(seen), "seen not stunned");
        h.assertTrue(!hidden.isNoAi() && !Stun.stunned(hidden), "hidden stunned");
        h.runAfterDelay(Stun.FLASHBANG_TICKS - 2, () -> h.assertTrue(seen.isNoAi(), "freed early"));
        h.runAfterDelay(Stun.FLASHBANG_TICKS + 2, () -> {
            h.assertTrue(!seen.isNoAi() && !Stun.stunned(seen), "still stunned");
            seen.discard();
            hidden.discard();
            for (BlockPos p : BlockPos.betweenClosed(o.offset(-4, -1, -2), o.offset(4, 2, 2))) {
                level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            }
            h.succeed();
        });
    }

    // Starts after the other flashbang test is done: a flash reaches 24 blocks and would re-stun this mob.
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", setupTicks = 160, timeoutTicks = 80)
    public static void flashbangStunFollowsTheConfig(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        BlockPos o = h.absolutePos(BlockPos.ZERO).above(150);
        for (BlockPos p : BlockPos.betweenClosed(o.offset(-4, -1, -2), o.offset(4, -1, 2))) {
            level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
        }
        Vec3 at = Vec3.atBottomCenterOf(o);
        Husk seen = husk(level, at.add(3, 0, 0));
        double before = ServerConfig.FLASHBANG_STUN_SECONDS.get();
        ServerConfig.FLASHBANG_STUN_SECONDS.set(1.0);
        h.assertTrue(Stun.flashbangTicks() == 20, "config not read back");
        try {
            ThrownCharge c = ThrownCharge.create(level, at.add(0, 0.2, 0), Vec3.ZERO, ItemStack.EMPTY,
                    new ChargeSpec(Stun.FLASHBANG, 1, 0.3f, false, false, 0, 0, 0.8f), 1, null);
            level.addFreshEntity(c);
            c.tick();
        } finally {
            ServerConfig.FLASHBANG_STUN_SECONDS.set(before);
        }
        h.assertTrue(seen.isNoAi() && Stun.stunned(seen), "seen not stunned");
        h.runAfterDelay(18, () -> h.assertTrue(seen.isNoAi(), "freed before 1 s"));
        h.runAfterDelay(22, () -> {
            h.assertTrue(!seen.isNoAi() && !Stun.stunned(seen), "still stunned after 1 s");
            seen.discard();
            for (BlockPos p : BlockPos.betweenClosed(o.offset(-4, -1, -2), o.offset(4, 2, 2))) {
                level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
            }
            h.succeed();
        });
    }

    private static Husk husk(ServerLevel level, Vec3 at) {
        Husk husk = new Husk(EntityType.HUSK, level);
        husk.setPersistenceRequired();
        husk.moveTo(at.x, at.y, at.z, 0, 0);
        level.addFreshEntity(husk);
        return husk;
    }
}
