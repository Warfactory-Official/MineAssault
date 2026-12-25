package com.wf.mineassault.craft;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.packs.api.Pack;
import com.wf.wflib.packs.api.PackHosts;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack.Metadata;
import net.minecraft.server.packs.repository.Pack.Position;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.world.flag.FeatureFlagSet;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.nio.file.Files;
import java.util.List;

/**
 * {@code data/} of content packs, under every other datapack: a world datapack replaces a shipped recipe by path.
 * {@code PackSpec.serverData()} FORBIDDEN: on top.
 */
final class PackData {
    private PackData() {
    }

    static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.SERVER_DATA) {
            return;
        }
        event.addRepositorySource(out -> {
            for (Pack p : MineAssault.packs().packs()) {
                // Zip roots are closed after the scan.
                if (p.origin() == Pack.Origin.ARCHIVE || Files.isDirectory(p.root().resolve("data"))) {
                    out.accept(new net.minecraft.server.packs.repository.Pack(
                            PackHosts.info(MineAssault.packs().spec(), p), PackHosts.resources(p),
                            new Metadata(Component.literal(p.description()), PackCompatibility.COMPATIBLE,
                                    FeatureFlagSet.of(), List.of(), false),
                            new PackSelectionConfig(true, Position.BOTTOM, false)));
                }
            }
        });
    }
}
