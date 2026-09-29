package com.wf.mineassault.gametest;

import com.mojang.authlib.GameProfile;
import com.norwood.ahf.stance.AhfStance;
import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.norwood.ahf.stance.StanceLogic;
import com.norwood.ahf.stance.StanceRequest;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.stance.RestLogic;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

import static com.wf.mineassault.gametest.GunGameTest.item;

/** MineAssault stance rules through AHF's server request path; weapon rest geometry. */
@GameTestHolder(MineAssault.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StanceGameTest {
    private StanceGameTest() {
    }

    /** On the template's stone floor (layer 0) at (1, 2, 1) facing +z, in the level (AHF ticks it), gun in slot 0. */
    static FakePlayer stander(GameTestHelper h, ResourceLocation gun) {
        PackGameTest.testContent(h);
        FakePlayer p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ma_stance"));
        Vec3 at = h.absoluteVec(new Vec3(1.5, 2, 1.5));
        p.moveTo(at.x, at.y, at.z, 0, 0);
        p.setYHeadRot(0);
        p.setPose(Pose.STANDING);
        p.setOnGround(true);
        p.getInventory().selected = 0;
        p.getInventory().items.set(0, new ItemStack(item(gun.toString())));
        h.getLevel().addFreshEntity(p);
        return p;
    }

    static StanceRequest req(Posture posture, float lean, Rest rest) {
        return new StanceRequest(posture, lean, rest, false, 0, 0);
    }

    /** Eye 1.62: stone + bottom slab (top 1.5) under the forend => rested; stone alone, a 2-high wall, none => not. */
    @GameTest(template = "empty")
    public static void restDetectionOnWallEdge(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.LMG);
        BlockPos wall = new BlockPos(1, 2, 2);
        BlockPos top = new BlockPos(1, 3, 2);
        try {
            h.assertFalse(RestLogic.rested(p), "no wall");
            h.setBlock(wall, Blocks.STONE);
            h.assertFalse(RestLogic.rested(p), "1-high wall: 0.47 below the forend");
            h.setBlock(top, Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            h.assertTrue(RestLogic.rested(p), "1.5-high wall edge under the forend");
            h.assertTrue(RestLogic.target(p, false, false) == Rest.RESTED, "rested");
            h.assertTrue(RestLogic.target(p, true, false) == Rest.BIPOD, "bipod on the edge (LMG has one)");
            p.setXRot(-60);
            h.assertFalse(RestLogic.rested(p), "looking 60 up");
            p.setXRot(0);
            h.setBlock(top, Blocks.STONE);
            h.assertFalse(RestLogic.rested(p), "2-high wall: forend inside it");
            h.setBlock(wall, Blocks.AIR);
            h.setBlock(top, Blocks.AIR);
            h.assertTrue(RestLogic.target(p, true, true) == Rest.BIPOD, "prone bipod, no wall");
            h.assertTrue(RestLogic.target(p, false, true) == Rest.NONE, "prone, bipod stowed");
            p.getInventory().items.set(0, new ItemStack(item(GunGameTest.RIFLE.toString())));
            h.assertTrue(RestLogic.target(p, true, true) == Rest.NONE, "no bipod on the rifle");
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Synced ADS on => sprint cleared by the next tick and again after a re-start; ADS off => sprint kept. */
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void noSprintWhileAds(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(p, new StanceRequest(Posture.STAND, 0, Rest.NONE, true, 0, 0)),
                            "ADS accepted");
                    p.setSprinting(true);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.get(p).ads(), "ADS synced");
                    h.assertFalse(p.isSprinting(), "sprint while ADS");
                    p.setSprinting(true);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    h.assertFalse(p.isSprinting(), "sprint restarted while ADS");
                    h.assertTrue(AhfStance.request(p, req(Posture.STAND, 0, Rest.NONE)), "ADS off");
                    p.setSprinting(true);
                })
                .thenIdle(2)
                .thenExecute(() -> h.assertTrue(p.isSprinting(), "sprint at hip"))
                .thenExecute(p::discard)
                .thenSucceed();
    }

    /** Cooldown, airborne, sprint-prone, slide cooldown, sprint lean, rest validity: refused on the server. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void stanceRuleRefusals(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertTrue(StanceLogic.fits(p, Posture.KNEEL) && !StanceLogic.suspended(p),
                            "setup: fits " + StanceLogic.fits(p, Posture.KNEEL) + ", suspended "
                                    + StanceLogic.suspended(p));
                    h.assertTrue(AhfStance.request(p, req(Posture.STAND, 0, Rest.NONE)), "no change");
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "kneel");
                    h.assertFalse(AhfStance.request(p, req(Posture.STAND, 0, Rest.NONE)), "cooldown");
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0.5F, Rest.NONE)), "lean: no cooldown");
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(p, req(Posture.STAND, 0, Rest.NONE)), "after cooldown");
                    p.setOnGround(false);
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertFalse(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "airborne");
                    p.setOnGround(true);
                    p.setSprinting(true);
                    h.assertFalse(AhfStance.request(p, req(Posture.PRONE, 0, Rest.NONE)), "sprint -> prone");
                    h.assertFalse(AhfStance.request(p, req(Posture.STAND, 0.5F, Rest.NONE)), "sprint lean");
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "slide");
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(p, req(Posture.STAND, 0, Rest.NONE)), "up");
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertFalse(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "slide cooldown");
                    p.setSprinting(false);
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.NONE)), "plain kneel");
                    h.assertFalse(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.RESTED)), "rested on nothing");
                })
                .thenIdle(12)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.NONE)), "prone");
                    h.assertFalse(AhfStance.request(p, req(Posture.PRONE, 0, Rest.BIPOD)), "rifle has no bipod");
                    p.getInventory().items.set(0, new ItemStack(item(GunGameTest.LMG.toString())));
                    h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.BIPOD)), "LMG bipod prone");
                })
                .thenExecute(p::discard)
                .thenSucceed();
    }
}
