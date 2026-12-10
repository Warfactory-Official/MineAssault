package com.wf.mineassault.pack.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.ArmorFeatures;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.armor.api.ArmorStacks;
import com.wf.wflib.armor.api.exo.ExoProfiles;
import com.wf.wflib.armor.api.exo.ExoServer;
import com.wf.wflib.armor.api.exo.ExoSpec;
import com.wf.wflib.armor.api.exo.ExoStacks;
import com.wf.wflib.nvg.api.NvgWorn;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * Test pack set {@code matest:suit}: helmet (built-in NVG, exposureCap 1, water breathing), chest (declares 3-piece
 * bonus: speed x1.1 + resistance II; own step height +0.5; unbreakable; 10000 FE cell, 100 FE/t, 100 FE per damage),
 * legs. FakePlayer does not tick => {@link ArmorFeatures#refresh}.
 */
@PrefixGameTestTemplate(false)
public final class SuitGameTest {
    private static final ResourceLocation HELMET = ResourceLocation.parse("matest:suit_helmet");
    private static final ResourceLocation CHEST = ResourceLocation.parse("matest:suit_chest");
    private static final ResourceLocation LEGS = ResourceLocation.parse("matest:suit_legs");

    private SuitGameTest() {
    }

    private static ItemStack stack(ResourceLocation id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(id));
    }

    private static ServerPlayer player(GameTestHelper h) {
        PackGameTest.testContent(h);
        return FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "suit"));
    }

    private static void wear(ServerPlayer p, EquipmentSlot slot, ItemStack s) {
        p.setItemSlot(slot, s);
        ArmorFeatures.refresh(p);
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void pieceBonusFollowsTheWorn(GameTestHelper h) {
        ServerPlayer p = player(h);
        double step = p.getAttributeValue(Attributes.STEP_HEIGHT);
        wear(p, EquipmentSlot.CHEST, stack(CHEST));
        h.assertTrue(Math.abs(p.getAttributeValue(Attributes.STEP_HEIGHT) - step - 0.5) < 1e-6,
                "step " + p.getAttributeValue(Attributes.STEP_HEIGHT));
        wear(p, EquipmentSlot.HEAD, stack(HELMET));
        h.assertTrue(p.hasEffect(MobEffects.WATER_BREATHING), "helmet effect");
        wear(p, EquipmentSlot.CHEST, ItemStack.EMPTY);
        wear(p, EquipmentSlot.HEAD, ItemStack.EMPTY);
        h.assertTrue(Math.abs(p.getAttributeValue(Attributes.STEP_HEIGHT) - step) < 1e-6, "step left behind");
        h.assertFalse(p.hasEffect(MobEffects.WATER_BREATHING), "helmet effect left behind");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void setBonusNeedsEveryPiece(GameTestHelper h) {
        ServerPlayer p = player(h);
        double speed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        wear(p, EquipmentSlot.HEAD, stack(HELMET));
        wear(p, EquipmentSlot.CHEST, stack(CHEST));
        h.assertFalse(p.hasEffect(MobEffects.DAMAGE_RESISTANCE), "bonus on 2 of 3");
        wear(p, EquipmentSlot.LEGS, stack(LEGS));
        MobEffectInstance r = p.getEffect(MobEffects.DAMAGE_RESISTANCE);
        h.assertTrue(r != null && r.getAmplifier() == 1, "set effect " + r);
        h.assertTrue(Math.abs(p.getAttributeValue(Attributes.MOVEMENT_SPEED) - speed * 1.1) < 1e-6,
                "set speed " + p.getAttributeValue(Attributes.MOVEMENT_SPEED));
        wear(p, EquipmentSlot.LEGS, ItemStack.EMPTY);
        h.assertFalse(p.hasEffect(MobEffects.DAMAGE_RESISTANCE), "set effect left behind");
        h.assertTrue(Math.abs(p.getAttributeValue(Attributes.MOVEMENT_SPEED) - speed) < 1e-6, "set speed left behind");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void emptyCellIsInert(GameTestHelper h) {
        ServerPlayer p = player(h);
        ItemStack chest = stack(CHEST);
        ExoSpec spec = ExoProfiles.of(chest);
        h.assertTrue(spec != null && spec.cell() != null && !spec.battery(), "cell spec " + spec);
        h.assertTrue(ExoStacks.charge(chest, spec.cell()) == 10000, "fresh cell not full");
        ExoStacks.setCharge(chest, spec.cell(), 0);
        double step = p.getAttributeValue(Attributes.STEP_HEIGHT);
        wear(p, EquipmentSlot.HEAD, stack(HELMET));
        wear(p, EquipmentSlot.LEGS, stack(LEGS));
        wear(p, EquipmentSlot.CHEST, chest);
        h.assertTrue(Math.abs(p.getAttributeValue(Attributes.STEP_HEIGHT) - step) < 1e-6, "dead chest applied step");
        h.assertFalse(p.hasEffect(MobEffects.DAMAGE_RESISTANCE), "dead chest declared the set");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void cellChargesAndPaysForHits(GameTestHelper h) {
        ServerPlayer p = player(h);
        ItemStack chest = stack(CHEST);
        ExoSpec.Cell cell = ExoProfiles.of(chest).cell();
        ExoStacks.setCharge(chest, cell, 5000);
        IEnergyStorage fe = chest.getCapability(Capabilities.EnergyStorage.ITEM);
        h.assertTrue(fe != null && fe.canReceive() && !fe.canExtract(), "cell capability " + fe);
        h.assertTrue(fe.receiveEnergy(500, false) == 100, "charge rate");
        h.assertTrue(ExoStacks.charge(chest, cell) == 5100, "charged " + ExoStacks.charge(chest, cell));
        p.setItemSlot(EquipmentSlot.CHEST, chest);
        ExoServer.hit(p, 10);
        h.assertTrue(ExoStacks.charge(p.getItemBySlot(EquipmentSlot.CHEST), cell) == 4100,
                "after hit " + ExoStacks.charge(p.getItemBySlot(EquipmentSlot.CHEST), cell));
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void unbreakableAndExposureCap(GameTestHelper h) {
        PackGameTest.testContent(h);
        ItemStack chest = stack(CHEST);
        h.assertFalse(chest.isDamageableItem(), "unbreakable chest shows durability");
        h.assertTrue(ArmorStacks.wear(chest, 50) == 0, "unbreakable chest wore");
        h.assertTrue(ArmorStacks.wear(stack(LEGS), 50) == 50, "legs did not wear");
        h.assertTrue(ArmorProfiles.specFor(stack(HELMET)).exposureCap() == 1.0, "helmet exposure cap");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void chestHasItsModuleSlots(GameTestHelper h) {
        PackGameTest.testContent(h);
        ItemStack chest = stack(CHEST);
        h.assertTrue(com.wf.wflib.armor.api.module.ModuleSlots.count(chest) == 3, "module slots "
                + com.wf.wflib.armor.api.module.ModuleSlots.of(chest));
        h.assertTrue(ResourceLocation.parse("matest:servo").equals(com.wf.wflib.armor.api.module.ModuleSlots.kind(chest, 2)),
                "third slot kind");
        com.wf.wflib.armor.api.module.ModuleSlots.set(chest, 1, new ItemStack(net.minecraft.world.item.Items.STICK));
        h.assertTrue(com.wf.wflib.armor.api.module.ModuleSlots.get(chest, 1).is(net.minecraft.world.item.Items.STICK)
                && com.wf.wflib.armor.api.module.ModuleSlots.installed(chest).size() == 1, "stored module");
        h.assertFalse(com.wf.wflib.armor.api.module.ModuleSlots.fits(chest, 0, new ItemStack(net.minecraft.world.item.Items.STICK)),
                "stick fits an artifact slot");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void helmetIsItsOwnGoggle(GameTestHelper h) {
        ServerPlayer p = player(h);
        wear(p, EquipmentSlot.HEAD, stack(HELMET));
        h.assertTrue(NvgWorn.nvg(p) == p.getItemBySlot(EquipmentSlot.HEAD), "helmet not the worn goggle");
        NvgWorn.set(p, NvgWorn.state(p).withDown(true));
        h.assertTrue(NvgWorn.down(p), "built-in goggle did not come down");
        wear(p, EquipmentSlot.HEAD, ItemStack.EMPTY);
        h.assertTrue(NvgWorn.nvg(p).isEmpty(), "goggle without helmet");
        h.succeed();
    }
}
