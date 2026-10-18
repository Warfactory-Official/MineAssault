package com.wf.mineassault.client;

import com.wf.mineassault.client.fx.GunFx;
import net.minecraft.client.DeltaTracker;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * {@link RenderFrameEvent} is posted by {@code Minecraft.runTick}, around {@code GameRenderer.render}. Flashback's
 * video export calls {@code GameRenderer.render} itself, so nothing posted per frame: weapon lights never rotated
 * their beam buffers, the viewmodel kept last frame's node points, scope and reticle state never reset. Anything
 * that renders without {@code runTick} gets the same event here, around its own {@code render} call.
 */
public final class FrameEvents {
    /** The event was posted for the {@code render} call now in progress. */
    private static boolean posted;

    private FrameEvents() {
    }

    /** Listener, highest priority: marks the frame as announced. */
    public static void onPre(RenderFrameEvent.Pre e) {
        posted = true;
        GunFx.checkClock();
    }

    /** {@code GameRenderer.render} entry. True => this call posted {@code Pre} itself and must post {@code Post}. */
    public static boolean begin(DeltaTracker delta) {
        if (posted) {
            return false;
        }
        ClientHooks.fireRenderFramePre(delta);
        return true;
    }

    /** {@code GameRenderer.render} exit. */
    public static void end(boolean synthesised, DeltaTracker delta) {
        posted = false;
        if (synthesised) {
            ClientHooks.fireRenderFramePost(delta);
        }
    }
}
