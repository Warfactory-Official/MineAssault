package com.wf.mineassault.anim.client;

import com.wf.ahf.hook.AhfHooks;
import com.wf.mineassault.anim.debug.HoldEditorScreen;
import com.wf.mineassault.anim.debug.PoseTuner;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code anim}. */
public final class AnimClient {
    private AnimClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(RegisterKeyMappingsEvent.class, PoseTuner::registerKeys);
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayer);
        NeoForge.EVENT_BUS.addListener(ThirdPersonArmAdapter::onRenderPlayerPost);
        AhfHooks.addHandTargets(ThirdPersonArmAdapter::targets);
        NeoForge.EVENT_BUS.addListener(ThirdPersonAnim::onRenderPlayerPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, PoseTuner::onTick);
        NeoForge.EVENT_BUS.addListener(PoseTuner::onCommands);
        NeoForge.EVENT_BUS.addListener(HoldEditorScreen::onRender);
    }
}
