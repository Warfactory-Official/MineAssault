package com.wf.mineassault.fx.client;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.fx.api.Replay;
import com.wf.wflib.suppression.api.Suppression;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code fx}. */
public final class FxClient {
    private FxClient() {
    }

    public static void register(IEventBus modBus) {
        Suppression.MUTES.register(MineAssault.id("replay"), 0, Replay::active);
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(() -> {
            ImpactFx.register();
            NearMiss.register();
        }));
        modBus.addListener(FxWorld::onReload);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, FrameEvents::onPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, GunFx::onTick);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, FxWorld::onTick);
        NeoForge.EVENT_BUS.addListener(MuzzleFx::onFrame);
        NeoForge.EVENT_BUS.addListener(LaserRender::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(CaseFlight::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(FlashlightFlare::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, WeaponLights::onFrame);
        WeaponLights.register();
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> GunFx.reset());
    }
}
