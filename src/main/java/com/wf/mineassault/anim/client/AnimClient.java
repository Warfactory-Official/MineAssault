package com.wf.mineassault.anim.client;

import com.wf.mineassault.anim.debug.PoseTuner;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code anim}. */
public final class AnimClient {
    private AnimClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(RegisterKeyMappingsEvent.class, PoseTuner::registerKeys);
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(ThirdPersonAnim::register));
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayer);
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayerPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, PoseTuner::onTick);
        NeoForge.EVENT_BUS.addListener(PoseTuner::onCommands);
    }
}
