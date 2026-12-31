package com.wf.mineassault.pack.gametest;

import com.mojang.authlib.GameProfile;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.armor.api.ArmorProfiles;
import com.wf.wflib.armor.api.ArmorSpec;
import com.wf.wflib.armor.api.ArmorStacks;
import com.wf.wflib.backpack.api.WornGear;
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
public final class SspGameTest {
    private static final List<String> COLOURS = List.of("white", "orange", "blue", "green", "brown", "yellow", "red", "olive",
            "slate", "cobalt", "hivis_orange", "hivis_yellow", "sand", "khaki", "salmon", "isg");

    private SspGameTest() {
    }

    private static ItemStack stack(GameTestHelper h, String path) {
        ItemStack s = new ItemStack(BuiltInRegistries.ITEM.get(Ids.parse("ma_stalker_remix:" + path)));
        h.assertFalse(s.isEmpty(), path + " not registered");
        return s;
    }

    private static ServerPlayer player(GameTestHelper h) {
        return FakePlayerFactory.get(h.getLevel(), new GameProfile(UUID.randomUUID(), "ssp"));
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void everySuitIsSealedAndTakesTheFilter(GameTestHelper h) {
        ItemStack filter = stack(h, "respirator_filter");
        for (String colour : COLOURS) {
            ServerPlayer p = player(h);
            ItemStack suit = stack(h, "ssp_" + colour);
            p.setItemSlot(EquipmentSlot.CHEST, suit);
            h.assertTrue(ArmorProfiles.specFor(suit).sealed(), colour + " not sealed");
            for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                h.assertTrue(ArmorStacks.occupies(suit, slot), colour + " leaves " + slot + " open");
            }
            h.assertTrue(WornGear.MASK.container(p).slots() == 1, colour + " filter slots");
            h.assertTrue(WornGear.MASK.container(p).canPlace(0, filter), colour + " refuses the filter");
            h.assertTrue(Respiration.pass(p, AirThreats.GAS) == 1, colour + " protects without a filter");
        }
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty")
    public static void aHoledSuitLeaksThroughItsMask(GameTestHelper h) {
        ServerPlayer p = player(h);
        ItemStack suit = stack(h, "ssp_yellow");
        p.setItemSlot(EquipmentSlot.CHEST, suit);
        WornGear.MASK.container(p).setItem(0, stack(h, "respirator_filter"));
        ItemStack worn = p.getItemBySlot(EquipmentSlot.CHEST);
        h.assertTrue(Math.abs(Respiration.pass(p, AirThreats.GAS) - 0.1) < 1e-9, "intact " + Respiration.pass(p, AirThreats.GAS));
        ArmorSpec spec = ArmorProfiles.specFor(worn);
        ArmorStacks.setCondition(worn, spec, ArmorStacks.condition(worn, spec) / 2);
        double half = Respiration.pass(p, AirThreats.GAS);
        h.assertTrue(Math.abs(half - 0.55) < 0.01, "half worn " + half);
        ArmorStacks.setCondition(worn, spec, 0);
        h.assertTrue(Respiration.pass(p, AirThreats.GAS) > 0.99, "ruined " + Respiration.pass(p, AirThreats.GAS));
        h.succeed();
    }
}
