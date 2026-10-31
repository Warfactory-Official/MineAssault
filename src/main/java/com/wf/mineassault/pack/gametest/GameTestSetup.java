package com.wf.mineassault.pack.gametest;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Gametest classes register with their system (off => none; no {@code @GameTestHolder}, scanned regardless). */
public final class GameTestSetup {

    private GameTestSetup() {
    }

    /** Gametest server: owners' test setup (registrations, requests) runs at mod construction. */
    public static boolean active() {
        return System.getProperty(PackGameTest.BUILTIN_PACKS_PROPERTY) != null;
    }

    public static void tests(IEventBus modBus, Class<?>... classes) {
        modBus.addListener(RegisterGameTestsEvent.class, e -> {
            for (Class<?> c : classes) {
                e.register(c);
            }
        });
    }
}
