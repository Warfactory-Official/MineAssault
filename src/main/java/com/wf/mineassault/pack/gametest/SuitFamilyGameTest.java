package com.wf.mineassault.pack.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.armor.api.ArmorResolution;
import com.wf.wflib.armor.api.ArmorStacks;
import com.wf.wflib.armor.api.ProtectionType;
import com.wf.wflib.backpack.api.WornGear;
import com.wf.wflib.mist.MustardGasMistEffect;
import com.wf.wflib.platform.ids.Ids;
import com.wf.wflib.respiration.api.AirThreats;
import com.wf.wflib.respiration.api.Respiration;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class SuitFamilyGameTest {
    private static final String LIGHT = "ma_suits:gunfight_light";
    private static final String MEDIUM = "ma_suits:gunfight_medium";
    private static final String FIELD = "ma_suits:field_basic";
    private static final String FIELD_ADVANCED = "ma_suits:field_advanced";
    private static final String GUNFIGHT_HEAVY = "ma_suits:gunfight_heavy";
    private static final String HEAVY = "ma_suits:primitive_heavy";
    private static final String CHEMICAL = "ma_suits:chemical_basic";
    private static final String FIRE = "ma_suits:fire_basic";
    private static final String MASK = "ma_suits:gas_mask";
    private static final String VEST = "ma_levka:6b45";
    private static final float HIT = 15.0F;

    private SuitFamilyGameTest() {
    }

    private static ItemStack stack(GameTestHelper h, String id) {
        ItemStack s = new ItemStack(BuiltInRegistries.ITEM.get(Ids.parse(id)));
        h.assertFalse(s.isEmpty(), id + " not registered");
        return s;
    }

    private static ServerPlayer wearing(GameTestHelper h, String suit) {
        ServerPlayer p = FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "family"));
        p.setItemSlot(EquipmentSlot.CHEST, stack(h, suit));
        return p;
    }

    private static double through(GameTestHelper h, String suit, ProtectionType type) {
        return ArmorResolution.resolveWhole(wearing(h, suit), null, type, HIT, false).through();
    }

    private static void covers(GameTestHelper h, String suit, boolean head) {
        ItemStack s = stack(h, suit);
        h.assertTrue(ArmorStacks.occupies(s, EquipmentSlot.HEAD) == head, suit + " head");
        for (EquipmentSlot slot : List.of(EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            h.assertTrue(ArmorStacks.occupies(s, slot), suit + " leaves " + slot + " open");
        }
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void gunfightSuitSoftensBulletsOnly(GameTestHelper h) {
        covers(h, LIGHT, false);
        h.assertFalse(ArmorProfiles.specFor(stack(h, LIGHT)).sealed(), "sealed: bullets would hole it");
        double bullet = through(h, LIGHT, ProtectionType.KINETIC);
        h.assertTrue(bullet > 0 && bullet < HIT * 0.6, "bullet through " + bullet);
        h.assertTrue(through(h, LIGHT, ProtectionType.CHEMICAL) == HIT, "chemical protection");
        h.assertTrue(WornGear.CARRIER.clash(wearing(h, LIGHT), stack(h, VEST)).isEmpty(), "refuses a vest");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void mediumGunfightSuitBeatsTheLightOne(GameTestHelper h) {
        covers(h, MEDIUM, false);
        h.assertFalse(ArmorProfiles.specFor(stack(h, MEDIUM)).sealed(), "sealed: bullets would hole it");
        for (ProtectionType type : List.of(ProtectionType.KINETIC, ProtectionType.SHARP, ProtectionType.IMPACT, ProtectionType.BLAST)) {
            double medium = through(h, MEDIUM, type);
            h.assertTrue(medium < through(h, LIGHT, type), type + " through " + medium);
        }
        h.assertTrue(through(h, MEDIUM, ProtectionType.CHEMICAL) == HIT, "chemical protection");
        h.assertTrue(WornGear.CARRIER.clash(wearing(h, MEDIUM), stack(h, VEST)).isEmpty(), "refuses a vest");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void fieldSuitSitsBetweenGunfightAndHazardSuits(GameTestHelper h) {
        covers(h, FIELD, false);
        h.assertTrue(ArmorProfiles.specFor(stack(h, FIELD)).sealed(), "not sealed");
        double bullet = through(h, FIELD, ProtectionType.KINETIC);
        h.assertTrue(bullet < HIT && bullet > through(h, LIGHT, ProtectionType.KINETIC), "bullet through " + bullet);
        String green = "ma_stalker_remix:ssp_green";
        for (ProtectionType type : List.of(ProtectionType.THERMAL, ProtectionType.CHEMICAL, ProtectionType.RADIATION, ProtectionType.ELECTRIC)) {
            double hazard = through(h, FIELD, type);
            h.assertTrue(hazard < HIT && hazard > through(h, green, type), type + " through " + hazard);
        }
        h.assertTrue(stack(h, FIELD).getMaxDamage() >= 2 * stack(h, green).getMaxDamage(), "wears out as fast as SSP");
        ServerPlayer p = wearing(h, FIELD);
        h.assertTrue(WornGear.MASK.clash(p, stack(h, MASK)).isEmpty(), "refuses the mask");
        h.assertTrue(WornGear.CARRIER.clash(p, stack(h, VEST)).isEmpty(), "refuses a vest");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void heavyGunfightSuitBeatsMediumAndScrapIron(GameTestHelper h) {
        covers(h, GUNFIGHT_HEAVY, false);
        h.assertFalse(ArmorProfiles.specFor(stack(h, GUNFIGHT_HEAVY)).sealed(), "sealed: bullets would hole it");
        for (ProtectionType type : List.of(ProtectionType.KINETIC, ProtectionType.SHARP, ProtectionType.IMPACT, ProtectionType.BLAST)) {
            double heavy = through(h, GUNFIGHT_HEAVY, type);
            h.assertTrue(heavy < through(h, MEDIUM, type), type + " through " + heavy);
            var row = ArmorProfiles.specFor(stack(h, GUNFIGHT_HEAVY)).row(type);
            var crude = ArmorProfiles.specFor(stack(h, HEAVY)).row(type);
            h.assertTrue(row.dt() >= crude.dt() && row.dr() >= crude.dr(), type + " trails the crude suit");
        }
        h.assertTrue(through(h, GUNFIGHT_HEAVY, ProtectionType.CHEMICAL) == HIT, "chemical protection");
        h.assertTrue(WornGear.CARRIER.clash(wearing(h, GUNFIGHT_HEAVY), stack(h, VEST)).isEmpty(), "refuses a vest");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void advancedFieldSuitBeatsTheFirstButTrailsTheSpecialists(GameTestHelper h) {
        covers(h, FIELD_ADVANCED, false);
        h.assertTrue(ArmorProfiles.specFor(stack(h, FIELD_ADVANCED)).sealed(), "not sealed");
        for (ProtectionType type : List.of(ProtectionType.KINETIC, ProtectionType.SHARP, ProtectionType.IMPACT, ProtectionType.BLAST)) {
            double hit = through(h, FIELD_ADVANCED, type);
            h.assertTrue(hit < through(h, FIELD, type) && hit > through(h, LIGHT, type), type + " through " + hit);
        }
        for (ProtectionType type : List.of(ProtectionType.THERMAL, ProtectionType.CHEMICAL, ProtectionType.RADIATION, ProtectionType.ELECTRIC)) {
            double hazard = through(h, FIELD_ADVANCED, type);
            h.assertTrue(hazard < through(h, FIELD, type) && hazard > through(h, "ma_stalker_remix:ssp_green", type), type + " through " + hazard);
        }
        ServerPlayer p = wearing(h, FIELD_ADVANCED);
        h.assertTrue(WornGear.MASK.clash(p, stack(h, MASK)).isEmpty(), "refuses the mask");
        h.assertTrue(WornGear.CARRIER.clash(p, stack(h, VEST)).isEmpty(), "refuses a vest");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void primitiveSuitOutweighsAndOutprotectsTheLightOne(GameTestHelper h) {
        covers(h, HEAVY, true);
        h.assertFalse(ArmorProfiles.specFor(stack(h, HEAVY)).sealed(), "sealed: bullets would hole it");
        for (ProtectionType type : List.of(ProtectionType.KINETIC, ProtectionType.SHARP, ProtectionType.IMPACT, ProtectionType.BLAST)) {
            double heavy = through(h, HEAVY, type);
            h.assertTrue(heavy < through(h, LIGHT, type), type + " through " + heavy);
        }
        ServerPlayer p = wearing(h, HEAVY);
        h.assertFalse(WornGear.CARRIER.clash(p, stack(h, VEST)).isEmpty(), "takes a vest");
        h.assertFalse(WornGear.MASK.clash(p, stack(h, MASK)).isEmpty(), "takes a mask under the helmet");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void chemicalSuitHoldsMustardButTrailsTheYellowSuit(GameTestHelper h) {
        covers(h, CHEMICAL, true);
        double tier = ArmorProfiles.specFor(stack(h, CHEMICAL)).row(ProtectionType.CHEMICAL).tier();
        double yellow = ArmorProfiles.specFor(stack(h, "ma_stalker_remix:ssp_yellow")).row(ProtectionType.CHEMICAL).tier();
        h.assertTrue(tier > MustardGasMistEffect.EXPOSURE_TIER * 1.1 && tier < yellow, "tier " + tier);
        double gas = through(h, CHEMICAL, ProtectionType.CHEMICAL);
        h.assertTrue(gas < HIT * 0.5 && gas > through(h, "ma_stalker_remix:ssp_yellow", ProtectionType.CHEMICAL), "gas through " + gas);
        h.assertTrue(through(h, CHEMICAL, ProtectionType.KINETIC) == HIT, "stops bullets");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void fireSuitHoldsFireButTrailsTheRedSuit(GameTestHelper h) {
        covers(h, FIRE, true);
        String red = "ma_stalker_remix:ssp_red";
        double tier = ArmorProfiles.specFor(stack(h, FIRE)).row(ProtectionType.THERMAL).tier();
        h.assertTrue(tier > 0 && tier < ArmorProfiles.specFor(stack(h, red)).row(ProtectionType.THERMAL).tier(), "tier " + tier);
        double fire = through(h, FIRE, ProtectionType.THERMAL);
        h.assertTrue(fire < HIT * 0.5 && fire > through(h, red, ProtectionType.THERMAL), "fire through " + fire);
        h.assertTrue(through(h, FIRE, ProtectionType.KINETIC) == HIT, "stops bullets");
        h.assertTrue(WornGear.MASK.clash(wearing(h, FIRE), stack(h, MASK)).isEmpty(), "refuses the mask");
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void gasMaskWorksWithTheChemicalSuitAndNeedsAFilter(GameTestHelper h) {
        ServerPlayer p = wearing(h, CHEMICAL);
        ItemStack mask = stack(h, MASK), filter = stack(h, "ma_stalker_remix:respirator_filter");
        h.assertTrue(WornGear.MASK.clash(p, mask).isEmpty(), "suit refuses the mask");
        p.setData(WornGear.MASK.worn, mask);
        h.assertTrue(Respiration.pass(p, AirThreats.GAS) == 1, "protects without a filter");
        h.assertTrue(WornGear.MASK.container(p).canPlace(0, filter), "refuses the filter");
        WornGear.MASK.container(p).setItem(0, filter);
        double gas = Respiration.pass(p, AirThreats.GAS);
        h.assertTrue(Math.abs(gas - 0.1) < 1e-9, "gas through " + gas);
        h.succeed();
    }
}
