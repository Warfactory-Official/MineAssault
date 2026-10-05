package com.wf.mineassault.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.client.item.GeneratedModels;
import com.wf.mineassault.pack.ContentPack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.util.Optional;

/** Every content pack = required, always-on client resource pack (models, textures, sounds, lang); plus generated item models. */
public final class ClientPacks {
    private ClientPacks() {
    }

    public static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) {
            return;
        }
        event.addRepositorySource(out -> {
            for (ContentPack p : MineAssault.content().packs()) {
                Pack pack = Pack.readMetaAndCreate(info(p), supplier(p), PackType.CLIENT_RESOURCES,
                        new PackSelectionConfig(true, Pack.Position.TOP, false));
                if (pack == null) {
                    throw new IllegalStateException("content pack " + p.id() + " (" + p.source()
                            + "): unreadable as a resource pack");
                }
                out.accept(pack);
            }
            out.accept(GeneratedModels.pack(MineAssault.content()));
        });
    }

    public static PackLocationInfo info(ContentPack p) {
        return new PackLocationInfo(MineAssault.MOD_ID + "/" + p.id(), Component.literal(p.description()),
                PackSource.BUILT_IN, Optional.empty());
    }

    public static Pack.ResourcesSupplier supplier(ContentPack p) {
        return p.origin() == ContentPack.Origin.ARCHIVE ? new FilePackResources.FileResourcesSupplier(p.source())
                : new PathPackResources.PathResourcesSupplier(p.source());
    }
}
