package com.wf.mineassault.gun;

import com.wf.mineassault.gun.gametest.ReloadGameTest;
import com.wf.mineassault.gun.gametest.GunGameTest;
import com.wf.mineassault.gun.gametest.WearGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.wflib.carry.api.Shoulder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.gun.client.GunClient;
import com.wf.mineassault.gun.debug.GunCommands;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Set;

/** Guns, magazines, backpacks, dropped gear; switching and actions. */
public final class GunSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "gun";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "wflib:backpack", "wflib:barrel", "wflib:magazine", "wflib:nvg", "wflib:sight", "wflib:sway");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, GunGameTest.class, ReloadGameTest.class, WearGameTest.class);
        GunContent.COMPONENTS.register(modBus);
        GunContent.ENTITIES.register(modBus);
        modBus.addListener(RegisterEvent.class, e -> GunItems.register(e, MineAssault.content()));
        modBus.addListener(GunItems::onModifyDefaultComponents);
        modBus.addListener(GunSystem::onRegisterPayloads);
        NeoForge.EVENT_BUS.addListener(GunItems::onReloaded);
        NeoForge.EVENT_BUS.addListener(GunActions::onServerTick);
        NeoForge.EVENT_BUS.addListener(Switching::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(Switching::onRightClickItem);
        NeoForge.EVENT_BUS.addListener(Switching::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(Switching::onLeftClickBlock);
        NeoForge.EVENT_BUS.addListener(Switching::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(Switching::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(Switching::onAttack);
        NeoForge.EVENT_BUS.addListener(Switching::onLogout);
        NeoForge.EVENT_BUS.addListener(Switching::onServerStopped);
        NeoForge.EVENT_BUS.addListener(GunActions::onServerStopped);
        NeoForge.EVENT_BUS.addListener(GunCommands::onRegister);
        Shoulder.WEAPONS.register(MineAssault.id("shoulder_only"), 0, new Shoulder.Weapon() {
            @Override
            public boolean matches(ItemStack carried) {
                return carried.is(Gates.SHOULDER_ONLY);
            }

            @Override
            public ResourceLocation gun(ItemStack carried) {
                return BuiltInRegistries.ITEM.getKey(carried.getItem());
            }
        });
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("gun-17");
        r.playToServer(GunCommand.TYPE, GunCommand.CODEC, (c, ctx) -> {
            ServerPlayer p = (ServerPlayer) ctx.player();
            PacketDistributor.sendToPlayer(p, new GunActionResult(c.kind(), GunActions.start(p, c.kind(), c.magSlot())));
        });
        r.playToServer(FillMag.TYPE, FillMag.CODEC, GunSystem::onFillMag);
        r.playToClient(GunActionResult.TYPE, GunActionResult.CODEC, (a, ctx) -> LocalGun.onActionResult(a));
    }

    private static void onFillMag(FillMag f, IPayloadContext ctx) {
        if (f.mix().isPresent() && f.count() < 1) {
            return;
        }
        int n = MagazineActions.fillRequested(ctx.player(), f.preset());
        ctx.player().displayClientMessage(n < 0 ? Component.translatable("mineassault.load.refused")
                : Component.translatable("mineassault.load.done", n), true);
    }

    @Override
    public void registerClient(IEventBus modBus) {
        GunClient.register(modBus);
    }
}
