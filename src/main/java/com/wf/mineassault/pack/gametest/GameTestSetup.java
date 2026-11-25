package com.wf.mineassault.pack.gametest;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

import java.util.Set;

/** Gametest classes register with their system (off => none; no {@code @GameTestHolder}, scanned regardless). */
public final class GameTestSetup {

    private GameTestSetup() {
    }

    /** Gametest server: owners' test setup (registrations, requests) runs at mod construction. */
    public static boolean active() {
        return System.getProperty(PackGameTest.BUILTIN_PACKS_PROPERTY) != null;
    }

    /** {@code -Dmineassault.gametest.only=A,B}: only these simple class names register. */
    public static void tests(IEventBus modBus, Class<?>... classes) {
        String only = System.getProperty("mineassault.gametest.only");
        Set<String> keep = only == null ? null : Set.of(only.split(","));
        modBus.addListener(RegisterGameTestsEvent.class, e -> {
            for (Class<?> c : classes) {
                if (keep == null || keep.contains(c.getSimpleName())) {
                    e.register(c);
                }
            }
        });
    }
}
