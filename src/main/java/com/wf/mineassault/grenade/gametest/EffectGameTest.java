package com.wf.mineassault.grenade.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.damage.api.event.ProjectileStrikeEvent;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Pack round {@code effects}: one test round per WFLib built-in ({@code matest:fx_*}), fired down from above. */
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = MineAssault.MOD_ID)
public final class EffectGameTest {
    private static final List<ProjectileStrikeEvent> STRIKES = new CopyOnWriteArrayList<>();

    private EffectGameTest() {
    }

    @SubscribeEvent
    public static void onStrike(ProjectileStrikeEvent e) {
        STRIKES.add(e);
    }

    /** {@code {id: wflib:ignite, on: hit, seconds: 3}}. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void igniteRoundSetsItsTargetAlight(GameTestHelper h) {
        Pig pig = pig(h);
        h.runAfterDelay(2, () -> {
            downOnto(h, "matest:fx_ignite", pig);
            h.assertTrue(pig.getRemainingFireTicks() == 60, "fire ticks " + pig.getRemainingFireTicks());
            h.succeed();
        });
    }

    /** Round 0.0032 HP ({@code 0.5 * 0.01 * 800^2 / 1000 * 0.001}) + {@code damage {minecraft:in_fire, 4}}. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void damageRoundAddsItsTypedHit(GameTestHelper h) {
        Pig pig = pig(h);
        h.runAfterDelay(2, () -> {
            float before = pig.getHealth();
            downOnto(h, "matest:fx_damage", pig);
            float dmg = before - pig.getHealth();
            h.assertTrue(Math.abs(dmg - 4.0032f) < 1e-3, "damage " + dmg + " != 4.0032");
            h.succeed();
        });
    }

    /** {@code thermal {pen: 25, wear: 2}}: the strike's threat, round pen 0. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void thermalRoundCarriesPenAndWear(GameTestHelper h) {
        Pig pig = pig(h);
        h.runAfterDelay(2, () -> {
            STRIKES.clear();
            long key = downOnto(h, "matest:fx_thermal", pig);
            ProjectileStrikeEvent s = STRIKES.stream().filter(e -> Long.valueOf(key).equals(e.key())).findFirst()
                    .orElse(null);
            h.assertTrue(s != null, "no strike");
            h.assertTrue(s.threat().penetrationMm() == 25f && s.threat().wearFactor() == 2f, "threat " + s.threat());
            h.succeed();
        });
    }

    /** {@code {id: wflib:explode, on: block, warhead: wflib:standard, size: 3}} on planks: the struck one goes. */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", batch = "ma_fx_explode", timeoutTicks = 100)
    public static void explodeRoundBlowsAHole(GameTestHelper h) {
        BlockPos floor = new BlockPos(1, 8, 1);
        for (BlockPos p : BlockPos.betweenClosed(floor.offset(-1, 0, -1), floor.offset(1, 0, 1))) {
            h.setBlock(p, Blocks.OAK_PLANKS);
        }
        KineticPreset p = preset("matest:fx_explode");
        Rounds.launch(h.getLevel(), p, h.absoluteVec(new Vec3(1.5, 12, 1.5)), new Vec3(0, -p.muzzleSpeed(), 0), null,
                null);
        h.succeedWhen(() -> h.assertBlockNotPresent(Blocks.OAK_PLANKS, floor));
    }

    private static Pig pig(GameTestHelper h) {
        return h.spawnWithNoFreeWill(EntityType.PIG, new Vec3(1.5, 2, 1.5));
    }

    private static KineticPreset preset(String id) {
        KineticPreset p = KineticPresets.get(ResourceLocation.parse(id));
        if (p == null) {
            throw new IllegalStateException(id + ": test packs not staged");
        }
        return p;
    }

    /** From 0.6 above the pig's box (the 0.3-inflated face would start inside), one step. */
    private static long downOnto(GameTestHelper h, String id, Pig pig) {
        KineticPreset p = preset(id);
        Vec3 at = pig.getBoundingBox().getCenter();
        long key = Rounds.launch(h.getLevel(), p, new Vec3(at.x, pig.getBoundingBox().maxY + 0.6, at.z),
                new Vec3(0, -p.muzzleSpeed(), 0), null, null);
        Rounds.step(h.getLevel(), key);
        Rounds.destroy(h.getLevel(), key);
        return key;
    }
}
