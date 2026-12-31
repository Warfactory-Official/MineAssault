package com.wf.mineassault.view;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.gun.GunContent;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.gun.client.ViewPort;
import com.wf.mineassault.pack.api.event.ContentReloadedEvent;
import com.wf.mineassault.view.debug.*;
import com.wf.wflib.cam.api.client.CameraEffects;
import com.wf.wflib.carry.api.client.CarryLook;
import com.wf.wflib.magazine.api.MagFill;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import com.wf.mineassault.gun.debug.GemRenderParity;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Wiring of {@code view}. */
final class ViewClient {
    private ViewClient() {
    }

    static void register(IEventBus modBus) {
        ViewPortImpl port = new ViewPortImpl();
        ViewPort.bind(port);
        PoseOverrides.init(FMLPaths.CONFIGDIR.get());
        com.wf.mineassault.anim.HoldEdits.init(FMLPaths.CONFIGDIR.get());
        DebugObservers.install();
        CameraEffects.register(pt -> 1.0f - Ease.smooth(LocalGun.ads(pt)));
        modBus.addListener(RegisterClientExtensionsEvent.class, ItemExtensions::onClientExtensions);
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(BarrelProbe::register));
        CarryLook.LOOKS.register(MineAssault.id("gun"), 0, stack -> {
            PackItemAppearance a = ItemExtensions.appearance(stack.getItem());
            return a == null ? null : a.carried(stack);
        });
        CarryLook.LOOKS.register(MineAssault.id("magazine"), 0, stack -> {
            MagRig rig = stack.getItem() instanceof PackMagazineItem mag && mag.def().display().model() != null ? GunModels.magRig(mag.def()) : null;
            return rig == null ? null : rig.carried(MagFill.contents(stack).total());
        });
        modBus.addListener(FMLClientSetupEvent.class, e -> GemRenderParity.register());
        modBus.addListener(GunModels::onReload);
        IconLayer.register(modBus);
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
                e -> e.registerEntityRenderer(GunContent.DROPPED_GEAR.get(), DroppedGearRenderer::new));
        modBus.addListener(EndClientResourceReloadEvent.class, e -> {
            PoseOverrides.load();
            com.wf.mineassault.anim.HoldEdits.load();
            ViewmodelRenderer.onReload();
            ItemExtensions.invalidateIcons();
        });
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onServerRules);
        NeoForge.EVENT_BUS.addListener(ContentReloadedEvent.class, e -> Minecraft.getInstance().execute(() -> {
            ItemExtensions.rebuildAppearances();
            BarrelItems.clear();
            ThirdPersonArmAdapter.clear();
        }));
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, BarrelProbe::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onFrame);
        NeoForge.EVENT_BUS.addListener(SightFocusFx::onGui);
        NeoForge.EVENT_BUS.addListener(CluScreen::onGui);
        NeoForge.EVENT_BUS.addListener(CluScreen::onLayer);
        NeoForge.EVENT_BUS.addListener(SpectateView::onTick);
        NeoForge.EVENT_BUS.addListener(ThirdPersonGuns::onTick);
        NeoForge.EVENT_BUS.addListener(PipScope::onFrame);
        NeoForge.EVENT_BUS.addListener(Reticle::onFrame);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, PipScope::onScroll);
        NeoForge.EVENT_BUS.addListener(PipScope::onLogout);
        NeoForge.EVENT_BUS.addListener(HelpingHandsViewmodel::onRenderHand);
        NeoForge.EVENT_BUS.addListener(ZoneHandsViewmodel::onRenderHand);
        NeoForge.EVENT_BUS.addListener(MagViewmodel::onRenderHand);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onRenderHand);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(ViewmodelTrace::onCommands);
        NeoForge.EVENT_BUS.addListener(BeltDebug::onCommands);
        NeoForge.EVENT_BUS.addListener(BeltDebug::onGui);
        NeoForge.EVENT_BUS.addListener(ClipCheck::onCommands);
        NeoForge.EVENT_BUS.addListener(ViewmodelTrace::onGameShutdown);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onFov);
        NeoForge.EVENT_BUS.addListener(ViewmodelRenderer::onCameraAngles);
    }
}
