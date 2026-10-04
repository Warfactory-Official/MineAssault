package com.wf.mineassault.pack;

import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.List;

/**
 * One installed pack. {@code source}: dir or zip; {@code builtin}: dir in the mod jar. {@code sha256}: hex over every
 * {@code mineassault/**.json}, sorted by path, each {@code path \0 length bytes}; then
 * {@code assets/<ns>/player_animator/**.json} likewise. Motion-defining and motion-target packs also hash their
 * GLB/glTF assets, and anchor-enabled packs hash their model assets. {@code defs}: registration order.
 */
public record ContentPack(String id, String description, List<String> requires, Path source, boolean zip,
                          boolean builtin, String sha256, List<ResourceLocation> defs) {
}
