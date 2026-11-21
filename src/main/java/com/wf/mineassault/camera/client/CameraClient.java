package com.wf.mineassault.camera.client;

import com.wf.mineassault.MineAssault;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code camera}. */
public final class CameraClient {
    /** The vanilla HUD the viewfinder replaces while scoped in. */
    private static final java.util.Set<net.minecraft.resources.ResourceLocation> HIDDEN = java.util.Set.of(
            VanillaGuiLayers.HOTBAR, VanillaGuiLayers.PLAYER_HEALTH, VanillaGuiLayers.ARMOR_LEVEL,
            VanillaGuiLayers.FOOD_LEVEL, VanillaGuiLayers.AIR_LEVEL, VanillaGuiLayers.EXPERIENCE_BAR,
            VanillaGuiLayers.EXPERIENCE_LEVEL, VanillaGuiLayers.SELECTED_ITEM_NAME, VanillaGuiLayers.VEHICLE_HEALTH,
            VanillaGuiLayers.JUMP_METER);

    private CameraClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(net.neoforged.bus.api.EventPriority.LOW, dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent.class,
                e -> CameraViewmodel.onReload());
        modBus.addListener(RegisterGuiLayersEvent.class, e -> e.registerAboveAll(MineAssault.id("camera_viewfinder"),
                LocalCamera::renderOverlay));
        NeoForge.EVENT_BUS.addListener(LocalCamera::onTick);
        NeoForge.EVENT_BUS.addListener(LocalCamera::onInteract);
        NeoForge.EVENT_BUS.addListener(LocalCamera::onScroll);
        NeoForge.EVENT_BUS.addListener(LocalCamera::onFov);
        NeoForge.EVENT_BUS.addListener(CameraViewmodel::onRenderHand);
        NeoForge.EVENT_BUS.addListener(RenderGuiLayerEvent.Pre.class, e -> {
            if (LocalCamera.held() && e.getName().equals(VanillaGuiLayers.CROSSHAIR)
                    || LocalCamera.scoped() && HIDDEN.contains(e.getName())) {
                e.setCanceled(true);
            }
        });
    }
}
