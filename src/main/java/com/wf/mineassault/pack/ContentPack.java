package com.wf.mineassault.pack;

import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.List;

/**
 * One installed pack. {@code tab}: shared creative-tab title, "" = own tab titled {@code description}. {@code mod}: providing mod id for {@link Origin#JAR}, else "". {@code sha256}: hex over every
 * {@code mineassault/**.json}, sorted by path, each {@code path \0 length bytes}; then
 * {@code assets/<ns>/player_animator/**.json} likewise, then every glTF/GLB asset. {@code defs}: registration order.
 */
public record ContentPack(String id, String description, String tab, List<String> requires, Path source, Origin origin, String mod,
                          String sha256, List<ResourceLocation> defs) {
    /**
     * JAR: {@code mineassault_packs/<dir>} in a mod file; ARCHIVE: {@code packs/<name>.zip};
     * DIRECTORY: {@code packs/<dir>}.
     */
    public enum Origin {
        JAR, ARCHIVE, DIRECTORY
    }
}
