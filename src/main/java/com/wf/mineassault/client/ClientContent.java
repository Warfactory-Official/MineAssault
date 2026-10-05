package com.wf.mineassault.client;

import com.wf.mineassault.ContentReload;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.hud.MagShape;
import com.wf.mineassault.client.view.ThirdPersonArmAdapter;
import com.wf.mineassault.net.PackHandshake;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentReloadedEvent;
import com.wf.mineassault.pack.PackException;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Client side of a content reload: reconcile with a remote server; refresh derived client state. */
final class ClientContent {
    private ClientContent() {
    }

    /**
     * Server pack list -> problem; null => matches. Mismatch against a remote server => reread the local packs once.
     * In-process server => content shared, reloaded by the server.
     */
    @Nullable
    static String sync(List<PackHandshake.Entry> server) {
        if (Minecraft.getInstance().hasSingleplayerServer()
                || PackHandshake.mismatch(server, PackHandshake.local()) == null) {
            return null;
        }
        try {
            Content fresh = ContentReload.read(MineAssault.packsDir());
            if (!fresh.packs().equals(MineAssault.content().packs())) {
                ContentReload.apply(fresh);
            }
        } catch (PackException e) {
            return ContentReload.problem(e);
        }
        return PackHandshake.mismatch(server, PackHandshake.local());
    }

    static void onReloaded(ContentReloadedEvent e) {
        Minecraft.getInstance().execute(() -> {
            MineAssaultClient.rebuildAppearances();
            MagShape.clear();
            ThirdPersonArmAdapter.clear();
            Minecraft.getInstance().reloadResourcePacks();
        });
    }
}
