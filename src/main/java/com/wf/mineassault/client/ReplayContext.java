package com.wf.mineassault.client;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Flashback replay state. A replayed client is its own recorded player: events the live client ignores because it
 * predicted them itself (own shots, own sounds) are the only copy a replay has. Flashback is optional, so this is
 * reflective; absent or failing => not a replay.
 */
public final class ReplayContext {
    private static final Logger LOG = LogUtils.getLogger();
    private static final MethodHandle IN_REPLAY = handle("isInReplay");
    private static final MethodHandle EXPORTING = handle("isExporting");
    private static final MethodHandle REPLAY_SERVER = replayServer();
    private static final MethodHandle CLIENT_RENDERING = clientRendering();
    private static final MethodHandle PROCESSING_SNAPSHOT = serverField("isProcessingSnapshot");
    private static final MethodHandle FAST_FORWARDING = serverField("fastForwarding");

    private ReplayContext() {
    }

    /** A Flashback replay is being played or exported. */
    public static boolean active() {
        // Flashback's flag is only refreshed at a few points; a live world must not read a stale "true" (the server's
        // copy of the shooter's own shot would play on top of the predicted one). The server check is computed live.
        return call(IN_REPLAY) && hasReplayServer();
    }

    private static boolean hasReplayServer() {
        try {
            return REPLAY_SERVER == null || REPLAY_SERVER.invoke() != null;
        } catch (Throwable t) {
            return true;
        }
    }

    /** A Flashback video export is rendering (frames are not driven by {@code Minecraft.runTick}). */
    public static boolean exporting() {
        return call(EXPORTING);
    }

    /**
     * The replay is seeking (fast-forwarding, or applying a snapshot): Flashback's own gate for transient effects.
     * A shot replayed then spawns its flash and cases on the particle clock of the moment the seek lands, so every
     * shot of the skipped stretch would appear at once.
     */
    public static boolean skipping() {
        if (REPLAY_SERVER == null || CLIENT_RENDERING == null) {
            return false;
        }
        try {
            Object server = REPLAY_SERVER.invoke();
            if (server == null) {
                return false;
            }
            // An export never clears Flashback's private processedSnapshot, so doClientRendering() stays false for
            // the whole render; its two public seek flags are the real signal there.
            if (exporting() && PROCESSING_SNAPSHOT != null && FAST_FORWARDING != null) {
                return (boolean) PROCESSING_SNAPSHOT.invoke(server) || (boolean) FAST_FORWARDING.invoke(server);
            }
            return !(boolean) CLIENT_RENDERING.invokeExact(server);
        } catch (Throwable t) {
            return false;
        }
    }

    private static MethodHandle replayServer() {
        try {
            Class<?> flashback = Class.forName("com.moulberry.flashback.Flashback");
            return MethodHandles.publicLookup().findStatic(flashback, "getReplayServer",
                    MethodType.methodType(Class.forName("com.moulberry.flashback.playback.ReplayServer")));
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Flashback is installed but its replay hooks did not resolve; replay handling is off", e);
            return null;
        }
    }

    private static MethodHandle clientRendering() {
        try {
            return MethodHandles.publicLookup().findVirtual(
                    Class.forName("com.moulberry.flashback.playback.ReplayServer"), "doClientRendering",
                    MethodType.methodType(boolean.class)).asType(MethodType.methodType(boolean.class, Object.class));
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Flashback is installed but its replay hooks did not resolve; replay handling is off", e);
            return null;
        }
    }

    private static MethodHandle serverField(String name) {
        try {
            return MethodHandles.publicLookup().findGetter(
                    Class.forName("com.moulberry.flashback.playback.ReplayServer"), name, boolean.class)
                    .asType(MethodType.methodType(boolean.class, Object.class));
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Flashback is installed but its replay hooks did not resolve; replay handling is off", e);
            return null;
        }
    }

    private static MethodHandle handle(String name) {
        try {
            return MethodHandles.publicLookup().findStatic(Class.forName("com.moulberry.flashback.Flashback"), name,
                    MethodType.methodType(boolean.class));
        } catch (ClassNotFoundException e) {
            return null;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOG.warn("Flashback is installed but its replay hooks did not resolve; replay handling is off", e);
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
