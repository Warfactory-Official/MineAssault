package com.wf.mineassault.pack.api.feature;

import com.google.gson.JsonElement;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * One {@code features} entry. Packs load before dependent mods construct => resolved against {@link Features#REGISTRY}
 * on first use; {@code PackLoader.checkLaunchers} (common setup, reload) resolves every entry, errors fail the load.
 */
public final class FeatureConfig {
    private final ResourceLocation id;
    private final JsonElement json;
    private final PackFeature.Target target;
    @Nullable
    private volatile Resolved resolved;

    private record Resolved(@Nullable PackFeature<?> feature, @Nullable Object config, @Nullable String error) {
    }

    public FeatureConfig(ResourceLocation id, JsonElement json, PackFeature.Target target) {
        this.id = id;
        this.json = json;
        this.target = target;
    }

    public ResourceLocation id() {
        return id;
    }

    /** Null => resolved; else why not. */
    @Nullable
    public String error() {
        return resolve().error();
    }

    public PackFeature<?> feature() {
        return ok().feature();
    }

    /** Decoded by {@code feature().codec()}. */
    public Object config() {
        return ok().config();
    }

    private Resolved ok() {
        Resolved r = resolve();
        if (r.error() != null) {
            throw new IllegalStateException("feature " + id + ": " + r.error());
        }
        return r;
    }

    private Resolved resolve() {
        Resolved r = resolved;
        if (r == null) {
            resolved = r = decode();
        }
        return r;
    }

    private Resolved decode() {
        PackFeature<?> f = Features.REGISTRY.get(id);
        if (f == null) {
            return new Resolved(null, null, "unknown feature, registered " + Features.REGISTRY.ids());
        }
        if (!f.targets().contains(target)) {
            return new Resolved(null, null, "not a " + target.name().toLowerCase(Locale.ROOT) + " feature");
        }
        DataResult<?> d = f.codec().parse(JsonOps.INSTANCE, json);
        return d.error().<Resolved>map(e -> new Resolved(null, null, e.message()))
                .orElseGet(() -> new Resolved(f, d.getOrThrow(), null));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FeatureConfig c && c.id.equals(id) && c.json.equals(json) && c.target == target;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, json, target);
    }
}
