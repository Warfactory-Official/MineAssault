package com.wf.mineassault.gun.client;

import com.wf.wflib.core.api.client.KeyContext;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.client.FreeLook;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.debug.GunVerify;
import com.wf.mineassault.pack.client.CompatibilityRowsClient;
import com.wf.mineassault.pack.api.event.ContentReloadedEvent;
import com.wf.wflib.nvg.api.client.NvgHand;
import com.wf.wflib.sway.api.PainSway;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientTooltipComponentFactoriesEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code gun}. */
public final class GunClient {
    private GunClient() {
    }

    public static void register(IEventBus modBus) {
        PainSway.YIELDS.register(MineAssault.id("gun"), 0, p -> p.getMainHandItem().getItem() instanceof GunItem);
        KeyContext.weapon(p -> p.getMainHandItem().getItem() instanceof GunItem);
        modBus.addListener(RegisterKeyMappingsEvent.class, GunKeys::register);
        modBus.addListener(RegisterKeyMappingsEvent.class, e -> e.register(FreeLook.KEY));
        modBus.addListener(RegisterClientTooltipComponentFactoriesEvent.class, CompatibilityRowsClient::register);
        if (GunVerify.ENABLED) {
            VerifyKeys.register(modBus);
        }
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(() -> {
            MaHud.register();
            MagSelect.register();
            MagLoadClient.register();
        }));
        NeoForge.EVENT_BUS.addListener(Crosshair::onRules);
        NeoForge.EVENT_BUS.addListener(LocalGun::onServerRules);
        NeoForge.EVENT_BUS.addListener(ContentReloadedEvent.class,
                e -> Minecraft.getInstance().execute(MagShape::clear));
        NeoForge.EVENT_BUS.addListener(LocalGun::onTick);
        NeoForge.EVENT_BUS.addListener(PackAmmoTooltip::onTooltip);
        NeoForge.EVENT_BUS.addListener(LocalGun::onFrame);
        NeoForge.EVENT_BUS.addListener(FreeLook::onFrame);
        NeoForge.EVENT_BUS.addListener(FreeLook::onCameraAngles);
        // Before WFLib's probe list (Alt + wheel) if rebound there: aimed => zoom.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, FreeLook::onScroll);
        NeoForge.EVENT_BUS.addListener(LocalGun::onInteract);
        NeoForge.EVENT_BUS.addListener(MagLoadClient::onInteract);
        NeoForge.EVENT_BUS.addListener(MagLoadClient::onTick);
        NeoForge.EVENT_BUS.addListener(MagLoadClient::onMovementInput);
        NeoForge.EVENT_BUS.addListener(MagLoadClient::onScreenOpening);
        NeoForge.EVENT_BUS.addListener(MagLoadClient::onRules);
        NvgHand.claim(MineAssault.id("held_gun"), () -> LocalGun.held() != null);
        NeoForge.EVENT_BUS.addListener(GunHud::onLayer);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            LocalGun.reset();
            MagLoadClient.reset();
        });
    }
}
