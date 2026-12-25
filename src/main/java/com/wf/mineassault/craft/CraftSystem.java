package com.wf.mineassault.craft;

import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.craft.client.CraftScreen;
import com.wf.mineassault.craft.gametest.CraftGameTest;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.RecipesUpdatedEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Set;

/** Gunsmith table, ammo press, armor smithing table: datapack recipes. Off => neither blocks nor recipes. */
public final class CraftSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "craft";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "view");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, CraftGameTest.class);
        CraftContent.register(modBus);
        modBus.addListener(PackData::onAddPackFinders);
        modBus.addListener(BuildCreativeModeTabContentsEvent.class, e -> {
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS
                    || e.getTabKey().equals(ResourceKey.create(Registries.CREATIVE_MODE_TAB, PackItems.tabId(PackItems.PARTS)))) {
                for (Station s : Station.values()) {
                    e.accept(CraftContent.item(s));
                }
            }
        });
        modBus.addListener(RegisterPayloadHandlersEvent.class, e -> e.registrar("craft-1")
                .playToServer(CraftRequest.TYPE, CraftRequest.CODEC,
                        (r, ctx) -> Crafting.handle((ServerPlayer) ctx.player(), r)));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        modBus.addListener(RegisterMenuScreensEvent.class, e -> {
            for (Station s : Station.values()) {
                e.register(CraftContent.menu(s), CraftScreen::new);
            }
        });
        NeoForge.EVENT_BUS.addListener(RecipesUpdatedEvent.class, e -> CraftScreen.onRecipes());
    }
}
