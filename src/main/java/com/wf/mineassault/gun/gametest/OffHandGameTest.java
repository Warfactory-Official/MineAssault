package com.wf.mineassault.gun.gametest;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.fire.gametest.FireGameTest.Shooter;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.OffHand;
import com.wf.wflib.armor.api.shield.ShieldItem;
import com.wf.wflib.armor.api.shield.Shields;
import com.wf.wflib.platform.ids.Ids;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class OffHandGameTest {
    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40, batch = "off_hand")
    public static void aTwoHandedGunSlingsTheOffHand(GameTestHelper h) {
        Shooter s = FireGameTest.shooter(h, GunGameTest.RIFLE);
        ServerPlayer p = s.p();
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ShieldItem.RIOT.get()));
        h.assertTrue(OffHand.slung(p) && !OffHand.busy(p), "slung");
        h.assertTrue(Shields.frame(p) == null, "slung shield covers nothing");
        p.gameMode.useItem(p, p.level(), p.getOffhandItem(), InteractionHand.OFF_HAND);
        h.assertTrue(!p.isUsingItem(), "slung shield raised");
        h.assertTrue(CommonHooks.onLivingSwapHandItems(p).isCanceled(), "rifle swapped into the off hand");
        FireGameTest.cleanUp(h, s);
        h.succeed();
    }

    @GameTest(templateNamespace = MineAssault.MOD_ID, template = "empty", timeoutTicks = 40, batch = "off_hand")
    public static void aPistolGoesOneHandedBesideAShield(GameTestHelper h) {
        Shooter s = FireGameTest.shooter(h, Ids.parse("matestb:pistol9"));
        ServerPlayer p = s.p();
        h.assertTrue(Recoil.pistolBrace(((GunItem) p.getMainHandItem().getItem()).def()), "test pistol's brace");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TORCH));
        h.assertTrue(OffHand.busy(p) && !OffHand.shield(p), "torch");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ShieldItem.RIOT.get()));
        h.assertTrue(OffHand.shield(p), "shield");
        p.gameMode.useItem(p, p.level(), p.getOffhandItem(), InteractionHand.OFF_HAND);
        h.assertTrue(Shields.raised(p), "raised");
        FireGameTest.cleanUp(h, s);
        h.succeed();
    }
}
