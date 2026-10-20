package com.wf.mineassault.client;

import com.wf.mineassault.client.fx.GunFx;
import net.minecraft.client.DeltaTracker;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * {@link RenderFrameEvent} is posted by {@code Minecraft.runTick}, around {@code GameRenderer.render}. Flashback's
 * video export calls {@code GameRenderer.render} itself, so nothing posted per frame: weapon lights never rotated
 * their beam buffers, the viewmodel kept last frame's node points, scope and reticle state never reset, and WFLib never
 * started a due sound (all of them waited for the export to end). Anything that renders without {@code runTick} gets
 * the same event here, around its own {@code render} call.
 *
 * <p>A posted {@code Pre} belongs to one {@code render} call, by index, not to a flag cleared when that call returns:
 * Flashback's no-GUI export cancels {@code render} part way, which skips any hook at its return.</p>
 */
public final class FrameEvents {
    /** Harness: {@code render} entries, and how many of them posted {@code Pre} themselves. */
    public static volatile int renders, synthesised;
    /** Index of the {@code render} call a posted {@code Pre} was for. */
    private static int pendingFor = -1;
    /** A synthesised frame whose {@code Post} has not been posted yet. */
    private static DeltaTracker owedPost;

    private FrameEvents() {
    }

    /** Listener, highest priority: the next {@code render} call has been announced. */
    public static void onPre(RenderFrameEvent.Pre e) {
        pendingFor = renders + 1;
        GunFx.checkClock();
        GunFx.due(e.getPartialTick().getGameTimeDeltaPartialTick(true));
    }

    /** {@code GameRenderer.render} entry. True => this call posted {@code Pre} itself and must post {@code Post}. */
    public static boolean begin(DeltaTracker delta) {
        if (owedPost != null) {
            // The last synthesised frame never reached its return (cancelled render): close it before this one.
            DeltaTracker owed = owedPost;
            owedPost = null;
            ClientHooks.fireRenderFramePost(owed);
        }
        int index = ++renders;
        if (pendingFor == index) {
            return false;
        }
        synthesised++;
        ClientHooks.fireRenderFramePre(delta);
        pendingFor = -1;
        owedPost = delta;
        return true;
    }

    /** {@code GameRenderer.render} exit. */
    public static void end(boolean synthesised, DeltaTracker delta) {
        if (synthesised && owedPost != null) {
            owedPost = null;
            ClientHooks.fireRenderFramePost(delta);
        }
    }
}
