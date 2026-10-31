package com.wf.mineassault.pack;

import com.wf.wflib.packs.api.Pack;
import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.List;

/** One installed pack. {@code tab}: shared creative-tab title, "" = own tab titled {@code description}. {@code defs}: registration order. */
public record ContentPack(Pack pack, String tab, List<ResourceLocation> defs) {
    public String id() {
        return pack.id();
    }

    public String description() {
        return pack.description();
    }

    public List<String> requires() {
        return pack.requires();
    }

    public Path source() {
        return pack.source();
    }

    public Pack.Origin origin() {
        return pack.origin();
    }

    public String mod() {
        return pack.mod();
    }

    public String sha256() {
        return pack.sha256();
    }
}
