package com.wf.mineassault.soldier;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.soldier.gametest.SoldierGameTest;
import com.wf.mineassault.fire.ShotFired;
import com.wf.wflib.soldier.api.SoldierControl;
import com.wf.wflib.soldier.api.SoldierServices;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.FastColor;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Set;

/** Soldiers that fight with the guns: the squad AI (WFLib's {@code soldier} system) and the spawn eggs that put it in the world. */
public final class SoldierSystem implements MineAssaultSystem {
    /** Set when the item registry opens (this class loads before Minecraft's registries exist in unit tests). */
    public static SoldierEggItem friendlyEgg, enemyEgg;

    @Override
    public String id() {
        return "soldier";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "fire", "grenade");
    }

    /**
     * Whether WFLib's soldier system is on. It is off by default and MineAssault does not require it: without it there are no soldier eggs, no
     * soldier tests and nothing is handed to the squad AI, and every gun still works.
     */
    public static boolean soldiers() {
        return com.wf.wflib.core.api.WFSystems.enabled("wflib:soldier");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        if (!soldiers()) {
            com.mojang.logging.LogUtils.getLogger().info("WFLib's soldiers are off: MineAssault's soldier eggs and squad AI hooks stand down");
            return;
        }
        GameTestSetup.tests(modBus, SoldierGameTest.class);
        modBus.addListener(RegisterEvent.class, e -> e.register(Registries.ITEM, helper -> {
            friendlyEgg = new SoldierEggItem(SoldierSides.Side.FRIENDLY, new Item.Properties());
            enemyEgg = new SoldierEggItem(SoldierSides.Side.ENEMY, new Item.Properties());
            helper.register(MineAssault.id("friendly_soldier_spawn_egg"), friendlyEgg);
            helper.register(MineAssault.id("enemy_soldier_spawn_egg"), enemyEgg);
        }));
        modBus.addListener(BuildCreativeModeTabContentsEvent.class, e -> {
            if (e.getTabKey() == CreativeModeTabs.SPAWN_EGGS) {
                e.accept(friendlyEgg);
                e.accept(enemyEgg);
            }
        });
        for (SoldierSides.Side side : SoldierSides.Side.values()) SoldierServices.side(side.team, side::spec);
        SoldierServices.weapon(new MaWeapon());
        SoldierServices.throwables(new MaThrowables());
        if (ModList.get().isLoaded("wfmedical")) SoldierServices.medical(new MaMedical());
        NeoForge.EVENT_BUS.addListener(ShotFired.class, shot -> SoldierControl.shotFired(shot.player, shot.origin));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        if (!soldiers()) return;
        modBus.addListener(RegisterColorHandlersEvent.Item.class, e -> {
            e.register((stack, tint) -> FastColor.ARGB32.opaque(tint == 0 ? 0x4B6B3A : 0xD9E3C4), friendlyEgg);
            e.register((stack, tint) -> FastColor.ARGB32.opaque(tint == 0 ? 0x7A2B24 : 0x1E1E1E), enemyEgg);
        });
    }
}
