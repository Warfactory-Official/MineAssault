package com.wf.mineassault.pack.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.armor.api.ArmorStacks;
import com.wf.wflib.hazard.api.ContaminationUtil;
import com.wf.wflib.hazard.api.HazardClass;
import com.wf.wflib.mist.api.MistEffect;
import com.wf.wflib.mist.api.MistEffects;
import com.wf.wflib.mist.api.MistEntity;
import com.wf.wflib.mist.api.WFFluids;
import com.wf.wflib.radiation.api.RadiationConfig;
import com.wf.wflib.respiration.api.AirThreats;
import com.wf.wflib.respiration.api.Respiration;
import com.wf.wflib.backpack.api.BackpackContainer;
import com.wf.wflib.backpack.api.WornGear;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * Test pack mask {@code matest:gasmask} (1 filter + 1 charcoal slot), {@code matest:mask_helmet} (built-in mask, 2
 * filters), filters {@code matest:nbc_filter} (nerve 0.95, radiation 0.8, 60 s) / {@code matest:dust_filter} (particle
 * 0.9 only).
 */
@PrefixGameTestTemplate(false)
public final class MaskGameTest {
    private static final ResourceLocation MASK = ResourceLocation.parse("matest:gasmask");
    private static final ResourceLocation HELMET = ResourceLocation.parse("matest:mask_helmet");

    private static final ResourceLocation NBC = ResourceLocation.parse("matest:nbc_filter");
    private static final ResourceLocation DUST = ResourceLocation.parse("matest:dust_filter");

    private MaskGameTest() {
    }

    private static ItemStack stack(ResourceLocation id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(id));
    }

    private static ServerPlayer player(GameTestHelper h) {
        return FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "mask"));
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void wornMaskSlotTakesOnlyItsPouch(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = player(h);
        h.assertTrue(WornGear.MASK.fits(stack(MASK)), "gasmask is not mask gear");
        h.assertFalse(WornGear.CARRIER.fits(stack(MASK)) || WornGear.BACKPACK.fits(stack(MASK)), "gasmask as other gear");
        p.setData(WornGear.MASK.worn, stack(MASK));
        BackpackContainer c = WornGear.MASK.container(p);
        h.assertTrue(c.slots() == 2, "slots " + c.slots());
        h.assertTrue(c.canPlace(0, stack(NBC)), "filter refused by filter slot");
        h.assertFalse(c.canPlace(0, new ItemStack(Items.CHARCOAL)), "charcoal in filter slot");
        h.assertTrue(c.canPlace(1, new ItemStack(Items.CHARCOAL)), "charcoal refused");
        h.assertFalse(c.canPlace(1, new ItemStack(Items.BREAD)), "bread in charcoal pouch");
        h.assertTrue(WornGear.CARRIER.container(p).slots() == 0 && WornGear.BACKPACK.container(p).slots() == 0,
                "mask opened other gear");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void builtInMaskRefusesSeparateMask(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = player(h);
        p.setItemSlot(EquipmentSlot.HEAD, stack(HELMET));
        h.assertTrue(WornGear.MASK.source(p) == p.getItemBySlot(EquipmentSlot.HEAD), "helmet is not the mask source");
        h.assertTrue(WornGear.MASK.container(p).slots() == 2, "built-in mask filter slots");
        h.assertFalse(WornGear.MASK.clash(p, stack(MASK)).isEmpty(), "separate mask under built-in mask");
        ServerPlayer q = player(h);
        q.setData(WornGear.MASK.worn, stack(MASK));
        h.assertTrue(ArmorStacks.blocked(q, EquipmentSlot.HEAD, stack(HELMET)), "mask helmet equipped over a worn mask");
        h.succeed();
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-9;
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void filtersSetPassThroughPerThreat(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = player(h);
        h.assertTrue(near(Respiration.pass(p, AirThreats.NERVE), 1), "no mask");
        p.setData(WornGear.MASK.worn, stack(MASK));
        h.assertTrue(near(Respiration.pass(p, AirThreats.NERVE), 1), "mask without filter");
        BackpackContainer c = WornGear.MASK.container(p);
        c.setItem(0, stack(NBC));
        h.assertTrue(near(Respiration.pass(p, AirThreats.NERVE), 0.05), "nbc nerve " + Respiration.pass(p, AirThreats.NERVE));
        c.setItem(0, stack(DUST));
        h.assertTrue(near(Respiration.pass(p, AirThreats.PARTICLE), 0.1) && near(Respiration.pass(p, AirThreats.NERVE), 1),
                "dust filter ratings");
        ServerPlayer q = player(h);
        q.setItemSlot(EquipmentSlot.HEAD, stack(HELMET));
        BackpackContainer b = WornGear.MASK.container(q);
        b.setItem(0, stack(NBC));
        b.setItem(1, stack(DUST));
        double two = Respiration.pass(q, AirThreats.NERVE);
        h.assertTrue(near(two, (0.05 + 1) / 2), "airflow split over 2 filters: " + two);
        ItemStack spent = stack(NBC);
        spent.setDamageValue(spent.getMaxDamage());
        b.setItem(0, spent);
        h.assertTrue(near(Respiration.pass(q, AirThreats.NERVE), 1), "spent filter still protects");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void inhaleWearsFiltersOncePerTick(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = player(h);
        p.setData(WornGear.MASK.worn, stack(MASK));
        BackpackContainer c = WornGear.MASK.container(p);
        c.setItem(0, stack(NBC));
        Respiration.inhale(p, AirThreats.NERVE, 1);
        Respiration.inhale(p, AirThreats.NERVE, 1);
        int once = c.getItem(0).getDamageValue();
        h.assertTrue(once <= 1, "worn twice in one tick: " + once);
        Respiration.wear(p, AirThreats.NERVE, 20 * 60 / 0.95 + 1);
        h.assertTrue(Respiration.spent(c.getItem(0)), "60 s nerve did not spend it: " + c.getItem(0).getDamageValue());
        h.assertTrue(p.getData(WornGear.MASK.worn).has(WornGear.MASK.contents.get()), "wear not on the worn mask");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void sarinSparesTheFilteredWearer(GameTestHelper h) {
        PackGameTest.testContent(h);
        Vec3 at = h.absoluteVec(new Vec3(1, 1, 1));
        MistEntity mist = MistEntity.spawn(h.getLevel(), WFFluids.SARIN.get(), at.x, at.y, at.z, 0.5f, 0.5f, 1);
        MistEffect sarin = MistEffects.get(WFFluids.SARIN.get());
        ServerPlayer bare = player(h);
        sarin.affect(mist, bare, 1.0);
        h.assertTrue(bare.hasEffect(MobEffects.DARKNESS), "unmasked: no miosis");
        ServerPlayer masked = player(h);
        masked.setData(WornGear.MASK.worn, stack(MASK));
        ServerPlayer filtered = player(h);
        filtered.setData(WornGear.MASK.worn, stack(MASK));
        WornGear.MASK.container(filtered).setItem(0, stack(NBC));
        sarin.affect(mist, masked, 1.0);
        sarin.affect(mist, filtered, 0.1);
        h.assertTrue(masked.hasEffect(MobEffects.DARKNESS), "filterless mask stopped sarin");
        h.assertFalse(filtered.hasEffect(MobEffects.DARKNESS), "nbc filter let 0.1 sarin through");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void radiationFilterCutsInhaledShareOnly(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = player(h);
        double bare = ContaminationUtil.calculateRadiationMod(p);
        p.setData(WornGear.MASK.worn, stack(MASK));
        WornGear.MASK.container(p).setItem(0, stack(NBC));
        double masked = ContaminationUtil.calculateRadiationMod(p);
        double share = RadiationConfig.get().inhaledShare();
        h.assertTrue(near(bare - masked, share * 0.8), "inhaled cut " + bare + " -> " + masked + ", share " + share);
        h.assertTrue(Respiration.pass(p, HazardClass.PARTICLE_FINE.threat) <= 0.5,
                "nbc filter not asbestos protection");
        h.succeed();
    }
}
