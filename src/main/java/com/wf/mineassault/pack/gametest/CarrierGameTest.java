package com.wf.mineassault.pack.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.armor.api.ArmorResolution;
import com.wf.wflib.armor.api.ArmorStacks;
import com.wf.wflib.armor.api.WornArmor;
import com.wf.wflib.backpack.api.BackpackContainer;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.ahf.part.HitboxPart;
import com.wf.wflib.damage.api.WFDamageTypes;
import com.wf.wflib.round.api.KineticPreset;
import com.wf.wflib.round.api.KineticPresets;
import com.wf.wflib.round.api.RoundDamageSource;
import com.wf.wflib.round.api.Rounds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import java.util.List;
import java.util.UUID;

/** Test pack carrier {@code matest:vest}: plate pocket (#matest:plates, armour) + 2 mag pouches + 1 general slot. */
@PrefixGameTestTemplate(false)
public final class CarrierGameTest {
    private static final ResourceLocation VEST = ResourceLocation.parse("matest:vest");
    private static final ResourceLocation PLATE = ResourceLocation.parse("matest:plate");
    private static final ResourceLocation STANAG = ResourceLocation.parse("matest:stanag");
    private static final ResourceLocation JACKET = ResourceLocation.parse("matest:rig_jacket");

    private CarrierGameTest() {
    }

    private static ItemStack stack(ResourceLocation id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(id));
    }

    /** Catalogue round {@code id} at {@code ms} m/s, torso hit. */
    private static DamageSource round(GameTestHelper h, String id, double ms) {
        KineticPreset k = KineticPresets.get(ResourceLocation.parse(id));
        Vec3 vel = new Vec3(ms / 20.0, 0.0, 0.0);
        return Rounds.source(h.getLevel(), k, null, null, Rounds.threat(k, vel), Vec3.ZERO, vel, 0L, vel,
                RoundDamageSource.LIVE, List.of(HitboxPart.TORSO));
    }

    private static ServerPlayer wearer(GameTestHelper h) {
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "carrier"));
        p.setData(WornGear.CARRIER.worn, stack(VEST));
        return p;
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void pouchesTakeOnlyTheirTags(GameTestHelper h) {
        PackGameTest.testContent(h);
        BackpackContainer c = WornGear.CARRIER.container(wearer(h));
        h.assertTrue(c.slots() == 4, "slots " + c.slots());
        h.assertTrue(c.canPlace(0, stack(PLATE)), "plate refused by plate pocket");
        h.assertFalse(c.canPlace(0, stack(STANAG)), "mag in plate pocket");
        h.assertTrue(c.canPlace(1, stack(STANAG)) && c.canPlace(2, stack(STANAG)), "mag refused by mag pouch");
        h.assertFalse(c.canPlace(1, stack(PLATE)), "plate in mag pouch");
        h.assertTrue(c.canPlace(3, new ItemStack(Items.BREAD)), "general slot refused bread");
        h.assertFalse(c.canPlace(1, new ItemStack(Items.BREAD)), "bread in mag pouch");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void platePocketArmoursTheTorsoOnly(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = wearer(h);
        BackpackContainer c = WornGear.CARRIER.container(p);
        c.setItem(0, stack(PLATE));
        c.setItem(1, stack(STANAG));
        WornArmor carrier = ArmorStacks.carrier(p, 1.0);
        h.assertTrue(carrier != null && carrier.layers().size() == 2, "carrier layers " + carrier);
        DamageSource kinetic = new DamageSource(h.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE)
                .getOrThrow(WFDamageTypes.PHYSICAL));
        double arm = ArmorResolution.resolveSlot(p, EquipmentSlot.CHEST, "left_arm", kinetic, 20.0F, false).through();
        h.assertTrue(arm == 20.0, "arm behind carrier: " + arm);
        ItemStack plate = c.getItem(0);
        int before = ArmorStacks.condition(plate, ArmorProfiles.specFor(plate));
        double torso = ArmorResolution.resolveSlot(p, EquipmentSlot.CHEST, "torso", kinetic, 20.0F, true).through();
        h.assertTrue(torso < 10.0, "torso through carrier + plate: " + torso);
        ItemStack worn = c.getItem(0);
        h.assertTrue(ArmorStacks.condition(worn, ArmorProfiles.specFor(worn)) < before, "plate not worn");
        h.assertTrue(c.getItem(1).is(BuiltInRegistries.ITEM.get(STANAG)), "mag pouch disturbed by write-back");
        h.succeed();
    }

    /** Built-in pack: 6B45 (Br2 soft) + Granit Br4 panels stop 7.62x39 PS (8.5 mm), not 7.62x54R 7N13 (11.5 mm). */
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void levka6b45TakesGranitAndStopsPs(GameTestHelper h) {
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "levka"));
        p.setData(WornGear.CARRIER.worn, stack(ResourceLocation.parse("ma_levka:6b45")));
        BackpackContainer c = WornGear.CARRIER.container(p);
        ItemStack granit = stack(ResourceLocation.parse("ma_levka:plate_granit_br4"));
        h.assertTrue(c.slots() == 1 && c.canPlace(0, granit), "6b45 pocket refused Granit");
        h.assertFalse(c.canPlace(0, new ItemStack(Items.BREAD)), "bread in plate pocket");
        c.setItem(0, granit);
        double ps = ArmorResolution.resolveSlot(p, EquipmentSlot.CHEST, "torso", round(h, "wflib:7.62x39/ball", 715), 20.0F, false).through();
        double ap = ArmorResolution.resolveSlot(p, EquipmentSlot.CHEST, "torso", round(h, "wflib:7.62x54r/ap", 830), 20.0F, false).through();
        h.assertTrue(ps < 1.0 && ap > ps + 5, "PS through " + ps + ", 7N13 through " + ap);
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void builtInRigHoldsPlatesAndRefusesSeparateGear(GameTestHelper h) {
        PackGameTest.testContent(h);
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "jacket"));
        ItemStack jacket = stack(JACKET);
        p.setItemSlot(EquipmentSlot.CHEST, jacket);
        BackpackContainer c = WornGear.CARRIER.container(p);
        h.assertTrue(c.bound() == p.getItemBySlot(EquipmentSlot.CHEST) && c.slots() == 2, "built-in rig " + c.slots());
        h.assertTrue(WornGear.BACKPACK.container(p).slots() == 0, "backpack from a blocking jacket");
        c.setItem(0, stack(PLATE));
        WornArmor rig = ArmorStacks.carrier(p, 1.0);
        h.assertTrue(rig != null && rig.layers().size() == 1, "built-in rig layers (plate only) " + rig);
        h.assertTrue(p.getItemBySlot(EquipmentSlot.CHEST).has(WornGear.CARRIER.contents.get()), "contents not on jacket");
        h.assertFalse(WornGear.CARRIER.clash(p, stack(VEST)).isEmpty(), "separate rig over built-in rig");
        h.assertFalse(WornGear.BACKPACK.blocker(p).isEmpty(), "backpack allowed with blocking jacket");
        ServerPlayer q = wearer(h);
        h.assertTrue(ArmorStacks.blocked(q, EquipmentSlot.CHEST, stack(JACKET)), "jacket equipped over a worn rig");
        h.succeed();
    }
}
