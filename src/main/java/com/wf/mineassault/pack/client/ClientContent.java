package com.wf.mineassault.pack.client;

import com.wf.mineassault.pack.ContentReload;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.api.event.ContentReloadedEvent;
import com.wf.wflib.packs.api.PackEntry;
import com.wf.wflib.packs.api.PackException;
import com.wf.wflib.packs.api.PackHost;
import com.wf.wflib.packs.api.PackReconciler;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Client side of a content reload: reconcile with a remote server; refresh derived client state. */
public final class ClientContent {
    private ClientContent() {
    }

    /**
     * {@link PackReconciler} of the host. Mismatch against a remote server => reread the local packs once.
     * In-process server => content shared, reloaded by the server.
     */
    @Nullable
    public static String sync(List<PackEntry> server) {
        if (Minecraft.getInstance().hasSingleplayerServer()
                || PackHost.mismatch(MineAssault.packs().spec(), server, MineAssault.packs().entries()) == null) {
            return null;
        }
        try {
            Content fresh = ContentReload.read();
            if (!fresh.packs().equals(MineAssault.content().packs())) {
                ContentReload.apply(fresh);
            }
        } catch (PackException e) {
            return ContentReload.problem(e);
        }
        return PackHost.mismatch(MineAssault.packs().spec(), server, MineAssault.packs().entries());
    }

    /** After every other client listener queued its cache rebuild. */
    static void onReloaded(ContentReloadedEvent e) {
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().reloadResourcePacks());
    }
}
