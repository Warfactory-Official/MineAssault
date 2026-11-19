package com.wf.mineassault.camera;

import com.norwood.ahf.hook.AhfHooks;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.PoseSets;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.camera.client.CameraClient;
import com.wf.mineassault.pack.PackItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.RegisterEvent;
import java.util.Set;

/**
 * Hand-held cameras: pack items ({@code cameras} defs), two hands on the body, scope in to look through the lens
 * (zoom with the wheel), left click = shutter. Photographs are WFLib's photo system ({@code wflib:photo}).
 */
public final class CameraSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "camera";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "view", "anim");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        modBus.addListener(RegisterEvent.class, e -> e.register(Registries.ITEM, helper -> MineAssault.content()
                .cameras().values().forEach(d -> PackItems.put(helper, d.id(), new CameraItem(d)))));
        modBus.addListener(RegisterPayloadHandlersEvent.class, CameraSystem::onRegisterPayloads);
        // Third person: the two-handed pistol hold (arms forward, hands together) with the camera at the face.
        AhfHooks.addPoseSet(e -> e.getMainHandItem().getItem() instanceof CameraItem ? PoseSets.PISTOL : null);
        AhfHooks.addGunAimProgress(1, e -> e.getMainHandItem().getItem() instanceof CameraItem ? 1 : Double.NaN);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("camera-1");
        r.playToServer(CameraPayloads.Fire.TYPE, CameraPayloads.Fire.CODEC,
                (f, ctx) -> CameraHandling.fire((ServerPlayer) ctx.player(), f.zoom()));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        CameraClient.register(modBus);
    }
}
