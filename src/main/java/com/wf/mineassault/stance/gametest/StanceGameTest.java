package com.wf.mineassault.stance.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.ahf.stance.*;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fire.ServerFire;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;
import com.wf.mineassault.pack.gametest.PackGameTest;
import com.wf.mineassault.stance.BipodAnchor;
import com.wf.mineassault.stance.RestLogic;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

import static com.wf.mineassault.gun.gametest.GunGameTest.item;

/** MineAssault stance rules through AHF's server request path; weapon rest geometry. */
@PrefixGameTestTemplate(false)
public final class StanceGameTest {
    private StanceGameTest() {
    }

    /** On the template's stone floor (layer 0) at (1, 2, 1) facing +z, in the level (AHF ticks it), gun in slot 0. */
    public static FakePlayer stander(GameTestHelper h, ResourceLocation gun) {
        return stander(h, gun, 1.5, 1.5);
    }

    public static FakePlayer stander(GameTestHelper h, ResourceLocation gun, double x, double z) {
        PackGameTest.testContent(h);
        FakePlayer p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "ma_stance"));
        Vec3 at = h.absoluteVec(new Vec3(x, 2, z));
        p.moveTo(at.x, at.y, at.z, 0, 0);
        p.setYHeadRot(0);
        p.setPose(Pose.STANDING);
        p.setOnGround(true);
        p.getInventory().selected = 0;
        p.getInventory().items.set(0, new ItemStack(item(gun.toString())));
        h.getLevel().addFreshEntity(p);
        return p;
    }

    public static StanceRequest req(Posture posture, float lean, Rest rest) {
        return new StanceRequest(posture, 0, 0, lean, rest, false, 0, 0);
    }

    /** Eye 1.62: stone + bottom slab (top 1.5) under the forend => rested; stone alone, a 2-high wall, none => not. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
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
            h.assertTrue(RestLogic.target(p, false, Posture.STAND, 0) == Rest.RESTED, "rested");
            h.assertTrue(RestLogic.target(p, true, Posture.STAND, 0) == Rest.BIPOD, "standing: bipod on the 1.5 wall");
            h.setBlock(top, Blocks.AIR);
            h.setBlock(wall, Blocks.COBBLESTONE_WALL);
            h.assertTrue(RestLogic.target(p, true, Posture.STAND, 0) == Rest.BIPOD, "standing: bipod on a wall post");
            h.setBlock(wall, Blocks.STONE);
            h.setBlock(top, Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            p.setXRot(-60);
            h.assertFalse(RestLogic.rested(p), "looking 60 up");
            p.setXRot(0);
            h.setBlock(top, Blocks.STONE);
            h.assertFalse(RestLogic.rested(p), "2-high wall: forend inside it");
            h.setBlock(wall, Blocks.AIR);
            h.setBlock(top, Blocks.AIR);
            h.assertTrue(RestLogic.target(p, true, Posture.PRONE, 0) == Rest.BIPOD, "prone bipod, floor ahead");
            h.assertTrue(RestLogic.target(p, false, Posture.PRONE, 0) == Rest.NONE, "prone, bipod stowed");
            p.getInventory().items.set(0, new ItemStack(item(GunGameTest.RIFLE.toString())));
            h.assertTrue(RestLogic.target(p, true, Posture.PRONE, 0) == Rest.NONE, "no bipod on the rifle");
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Synced ADS on => sprint cleared by the next tick and again after a re-start; ADS off => sprint kept. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40)
    public static void noSprintWhileAds(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.request(p, new StanceRequest(Posture.STAND, 0, 0, 0, Rest.NONE, true, 0, 0)),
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
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 100)
    public static void stanceRuleRefusals(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertTrue(StanceLogic.fits(p, Posture.KNEEL, 0) && !StanceLogic.suspended(p),
                            "setup: fits " + StanceLogic.fits(p, Posture.KNEEL, 0) + ", suspended "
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

    /** Seat ahead of {@code (3, 2, 3)} facing +z: block at {@code (3, 2, 4)} = one up. */
    private static final BlockPos AHEAD = new BlockPos(3, 2, 4);

    /**
     * Seat = collider top in the forend window of the posture + level eye: floor prone; slab kneeling; block kneel high
     * / stand low; wall and fence (1.5) standing; 2-high wall none.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7")
    public static void bipodSeatHeights(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.LMG, 3.5, 3.5);
        try {
            seat(h, p, Posture.PRONE, 0, 2.0, "prone, floor");
            seat(h, p, Posture.STAND, 0, Double.NaN, "standing, nothing");
            seat(h, p, Posture.KNEEL, 0, Double.NaN, "kneeling, nothing");
            h.setBlock(AHEAD, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2));
            seat(h, p, Posture.PRONE, 0, 2.125, "prone, 2 snow layers");
            h.setBlock(AHEAD, Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            seat(h, p, Posture.PRONE, 0, Double.NaN, "prone, slab");
            seat(h, p, Posture.KNEEL, 0, 2.5, "kneeling, slab");
            h.setBlock(AHEAD, Blocks.STONE);
            seat(h, p, Posture.PRONE, 0, Double.NaN, "prone, block");
            seat(h, p, Posture.KNEEL, 0, Double.NaN, "kneeling, block");
            seat(h, p, Posture.KNEEL, 1, 3.0, "kneel high, block");
            seat(h, p, Posture.STAND, -2, 3.0, "stand low, block");
            seat(h, p, Posture.STAND, 0, Double.NaN, "standing, block");
            h.assertTrue(RestLogic.seatLevel(p, Posture.KNEEL, 0) == 1, "deploy kneeling at a block => kneel high");
            h.setBlock(AHEAD, Blocks.COBBLESTONE_WALL);
            seat(h, p, Posture.STAND, 0, 3.5, "standing, wall");
            h.setBlock(AHEAD, Blocks.OAK_FENCE);
            seat(h, p, Posture.STAND, 0, 3.5, "standing, fence");
            h.setBlock(AHEAD, Blocks.STONE);
            h.setBlock(AHEAD.above(), Blocks.STONE);
            for (Posture q : new Posture[]{Posture.STAND, Posture.KNEEL, Posture.PRONE}) {
                for (int l = q.minLevel(); l <= q.maxLevel(); l++) {
                    seat(h, p, q, l, Double.NaN, q + " " + l + ", 2-high wall");
                }
            }
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Rifle braced on a 3-wide 1.5 wall: limits; A / D slide stops at each end, held + rested throughout. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7")
    public static void braceSlidesAlongWall(GameTestHelper h) {
        FakePlayer p = stander(h, GunGameTest.RIFLE, 3.5, 3.5);
        try {
            h.assertTrue(RestLogic.brace(p, Posture.STAND, 0) == null, "nothing ahead");
            for (int x = 2; x <= 4; x++) {
                h.setBlock(new BlockPos(x, 2, 4), Blocks.STONE);
                h.setBlock(new BlockPos(x, 3, 4),
                        Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            }
            BipodAnchor.Anchor a = RestLogic.brace(p, Posture.STAND, 0);
            h.assertTrue(a != null && a.yawLimit() == BipodAnchor.BRACE_YAW_LIMIT, "braced: " + a);
            h.assertTrue(BipodAnchor.turn(p, a, 0, 30).yaw() == a.yaw() + BipodAnchor.BRACE_YAW_LIMIT, "yaw limit");
            h.assertTrue(BipodAnchor.clampPitch(a, -90) == -BipodAnchor.BRACE_PITCH_LIMIT, "pitch limit");
            h.assertTrue(RestLogic.brace(p, Posture.PRONE, 0) == null, "no brace lying");
            for (int side : new int[]{1, -1}) {
                BipodAnchor.Anchor b = a;
                for (BipodAnchor.Slide s; (s = BipodAnchor.slide(p, b, 0, side * BipodAnchor.BRACE_SLIDE)) != null; ) {
                    b = s.anchor();
                    p.setPos(s.pos());
                    h.assertTrue(RestLogic.braceHolds(p, b, Posture.STAND, 0) && RestLogic.rested(p),
                            "held at " + b.pivot());
                }
                double end = h.relativeVec(b.pivot()).x;
                h.assertTrue(side > 0 ? end > 4.95 && end <= 5 + 1e-6 : end < 2.05 && end >= 2 - 1e-6,
                        "side " + side + " stopped at " + end);
                p.setPos(BipodAnchor.place(p, a, 0));
            }
        } finally {
            p.discard();
        }
        h.succeed();
    }

    /** Seat top at relative {@code y}; NaN => none. */
    private static void seat(GameTestHelper h, FakePlayer p, Posture posture, int level, double y, String what) {
        BipodAnchor.Anchor a = BipodAnchor.seat(p, posture, level);
        h.assertTrue(Double.isNaN(y) ? a == null
                : a != null && Math.abs(a.pivot().y - h.absoluteVec(new Vec3(0, y, 0)).y) < 1e-6, what + ": " + a);
    }

    /** Real connection at (3, 2, 3) facing +z on the floor: {@code ServerFire} re-checks rest (fake players skipped). */
    private static ServerPlayer gunner(GameTestHelper h) {
        ServerPlayer p = FireGameTest.player(h, GunGameTest.LMG, h.absoluteVec(new Vec3(3.5, 2, 3.5))).p();
        p.setOnGround(true);
        return p;
    }

    private static void forget(ServerPlayer p) {
        ServerFire.forget(p);
        p.discard();
    }

    /** Request path: kneel high + BIPOD on the block one up; stand => dropped (server re-check). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7", timeoutTicks = 60)
    public static void bipodCrouchedOnBlock(GameTestHelper h) {
        ServerPlayer p = gunner(h);
        h.startSequence()
                .thenExecute(() -> {
                    h.assertFalse(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.BIPOD).withLevel(1)),
                            "kneel high, nothing ahead");
                    h.setBlock(AHEAD, Blocks.STONE);
                    h.assertFalse(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.BIPOD)), "kneel, block too high");
                    h.assertTrue(AhfStance.request(p, req(Posture.KNEEL, 0, Rest.BIPOD).withLevel(1)),
                            "kneel high, block one up");
                })
                .thenIdle(8)
                .thenExecute(() -> {
                    h.assertTrue(AhfStance.get(p).rest() == Rest.BIPOD, "seated");
                    h.assertTrue(BipodAnchor.get(p) != null, "anchored");
                    h.assertTrue(AhfStance.request(p, req(Posture.STAND, 0, Rest.BIPOD)), "stand, bipod kept");
                })
                .thenIdle(8)
                .thenExecute(() -> h.assertTrue(AhfStance.get(p).rest() == Rest.NONE,
                        "standing: rest " + AhfStance.get(p).rest()))
                .thenExecute(() -> forget(p))
                .thenSucceed();
    }

    /** Prone + BIPOD on the floor. */
    private static ServerPlayer seatedProne(GameTestHelper h) {
        ServerPlayer p = gunner(h);
        h.assertTrue(AhfStance.request(p, req(Posture.PRONE, 0, Rest.BIPOD)), "prone bipod");
        return p;
    }

    /**
     * Swing 1 deg at a time through +360 then -720 (owner's path): pivot fixed, body on its arc, yaw stops at
     * +-{@link BipodAnchor#YAW_LIMIT}; the server keeps BIPOD.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7", timeoutTicks = 60)
    public static void bipodPivotsThroughFullTurn(GameTestHelper h) {
        ServerPlayer p = seatedProne(h);
        h.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertTrue(p.getPose() == Pose.SWIMMING, "prone box: " + p.getPose());
                    BipodAnchor.Anchor a = BipodAnchor.get(p);
                    h.assertTrue(a != null, "anchored");
                    h.assertTrue(sweep(h, p, a, 360) == a.yaw() + BipodAnchor.YAW_LIMIT, "+360 stops at the limit");
                    h.assertTrue(sweep(h, p, a, -720) == a.yaw() - BipodAnchor.YAW_LIMIT, "-720 stops at the limit");
                    h.assertTrue(BipodAnchor.get(p) == a, "same anchor");
                })
                .thenIdle(8)
                .thenExecute(() -> h.assertTrue(AhfStance.get(p).rest() == Rest.BIPOD,
                        "server re-check on the arc: " + AhfStance.get(p).rest()))
                .thenExecute(() -> forget(p))
                .thenSucceed();
    }

    /** Steps of 1 deg toward {@code total}, each applied like the owner; asserts pivot distance and limit; final yaw. */
    private static float sweep(GameTestHelper h, ServerPlayer p, BipodAnchor.Anchor a, int total) {
        for (int i = 0; i < Math.abs(total); i++) {
            BipodAnchor.Turn t = BipodAnchor.turn(p, a, p.getYRot(), p.getYRot() + Math.signum(total));
            p.setYRot(t.yaw());
            p.setPos(t.pos());
            double r = Math.hypot(p.getX() - a.pivot().x, p.getZ() - a.pivot().z);
            h.assertTrue(Math.abs(r - a.radius()) < 1e-6, "off the arc at " + t.yaw() + ": " + r);
            h.assertTrue(Math.abs(t.yaw() - a.yaw()) <= BipodAnchor.YAW_LIMIT + 1e-4, "past the limit: " + t.yaw());
            h.assertTrue(Math.abs(p.getY() - a.floor()) <= BipodAnchor.STEP + 1e-6, "step " + (p.getY() - a.floor()));
        }
        return p.getYRot();
    }

    /**
     * Obstacle at the body's side (box reaches it at +-19.5 deg): full block, slab, wall run (east-west; a lone post is
     * out of reach), 3 snow layers stop the swing
     * before it; 2 snow layers / carpet (<= 1/8) are stepped onto and the swing reaches the limit.
     */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7", timeoutTicks = 100)
    public static void bipodSwingCollides(GameTestHelper h) {
        ServerPlayer p = seatedProne(h);
        BlockState[] stop = {Blocks.STONE.defaultBlockState(),
                Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM),
                Blocks.COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP, false)
                        .setValue(WallBlock.EAST_WALL, WallSide.LOW).setValue(WallBlock.WEST_WALL, WallSide.LOW),
                Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3)};
        BlockState[] pass = {Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2),
                Blocks.WHITE_CARPET.defaultBlockState()};
        h.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    BipodAnchor.Anchor a = BipodAnchor.get(p);
                    h.assertTrue(a != null, "anchored");
                    Vec3 home = p.position();
                    float yaw = p.getYRot();
                    for (int side : new int[]{1, -1}) {
                        BlockPos at = new BlockPos(3 + side, 2, 3);
                        for (BlockState b : stop) {
                            h.setBlock(at, b);
                            float end = sweep(h, p, a, side * 90);
                            float swung = (end - a.yaw()) * side;
                            h.assertTrue(swung > 15 && swung < 19.5F, b + " side " + side + ": swung " + swung);
                            h.assertTrue(p.level().noCollision(p, p.getBoundingBox().deflate(1e-7)), b + " overlap");
                            p.setPos(home);
                            p.setYRot(yaw);
                        }
                        for (BlockState b : pass) {
                            h.setBlock(at, b);
                            float end = sweep(h, p, a, side * 90);
                            h.assertTrue(end == a.yaw() + side * BipodAnchor.YAW_LIMIT, b + " side " + side + ": " + end);
                            p.setPos(home);
                            p.setYRot(yaw);
                        }
                        h.setBlock(at, Blocks.AIR);
                    }
                })
                .thenExecute(() -> forget(p))
                .thenSucceed();
    }

    /** Body knocked off its arc (1 block back): server drops BIPOD. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "floor7", timeoutTicks = 60)
    public static void bipodDroppedOffItsArc(GameTestHelper h) {
        ServerPlayer p = seatedProne(h);
        h.startSequence()
                .thenIdle(3)
                .thenExecute(() -> {
                    h.assertTrue(BipodAnchor.get(p) != null, "anchored");
                    p.setPos(p.position().add(0, 0, -1));
                })
                .thenIdle(8)
                .thenExecute(() -> h.assertTrue(AhfStance.get(p).rest() == Rest.NONE,
                        "off the arc: " + AhfStance.get(p).rest()))
                .thenExecute(() -> forget(p))
                .thenSucceed();
    }
}
