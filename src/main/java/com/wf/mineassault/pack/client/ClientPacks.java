package com.wf.mineassault.pack.client;

import com.wf.mineassault.MineAssault;
import net.minecraft.server.packs.PackType;
import net.neoforged.neoforge.event.AddPackFindersEvent;

/** Generated item models; content packs are offered by wflib (listener order: wflib's source first, this one on top). */
public final class ClientPacks {
    private ClientPacks() {
    }

    public static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) {
            return;
        }
        event.addRepositorySource(out -> {
            out.accept(GeneratedModels.pack(MineAssault.content()));
            out.accept(GeneratedModels.spareBarrelPack());
        });
    }
}
