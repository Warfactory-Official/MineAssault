package com.wf.mineassault.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Flashback replay state. A replayed client is its own recorded player: events the live client ignores because it
 * predicted them itself (own shots, own sounds) are the only copy a replay has. Flashback is optional, so this is
 * reflective; absent or failing => not a replay.
 */
public final class ReplayContext {
    private static final MethodHandle IN_REPLAY = handle("isInReplay");
    private static final MethodHandle EXPORTING = handle("isExporting");

    private ReplayContext() {
    }

    /** A Flashback replay is being played or exported. */
    public static boolean active() {
        return call(IN_REPLAY);
    }

    /** A Flashback video export is rendering (frames are not driven by {@code Minecraft.runTick}). */
    public static boolean exporting() {
        return call(EXPORTING);
    }

    private static MethodHandle handle(String name) {
        try {
            return MethodHandles.publicLookup().findStatic(Class.forName("com.moulberry.flashback.Flashback"), name,
                    MethodType.methodType(boolean.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private static boolean call(MethodHandle h) {
        if (h == null) {
            return false;
        }
        try {
            return (boolean) h.invokeExact();
        } catch (Throwable t) {
            return false;
        }
    }
}
