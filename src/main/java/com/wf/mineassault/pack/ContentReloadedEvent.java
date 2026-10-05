package com.wf.mineassault.pack;

import net.neoforged.bus.api.Event;

/**
 * {@code NeoForge.EVENT_BUS}, after a content reload swapped {@code MineAssault.content()} and rebound every pack
 * item. Thread: server thread ({@code /reload}) or client thread (reconcile with a remote server); integrated server
 * => client listeners hop threads.
 */
public final class ContentReloadedEvent extends Event {
    private final Content content;

    public ContentReloadedEvent(Content content) {
        this.content = content;
    }

    public Content content() {
        return content;
    }
}
