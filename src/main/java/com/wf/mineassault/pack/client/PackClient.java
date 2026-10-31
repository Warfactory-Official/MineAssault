package com.wf.mineassault.pack.client;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code pack}. */
public final class PackClient {
    private PackClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(ClientPacks::onAddPackFinders);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, ClientContent::onReloaded);
    }
}
