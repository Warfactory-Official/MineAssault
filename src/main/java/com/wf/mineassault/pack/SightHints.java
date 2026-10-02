package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.fire.SightDynamics;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Legacy Blender {@code extras.mineassaultSight} reader for unannotated packs during migration.
 * Canonical optics use {@code sight.channels} with semantic eye/lens roles.
 *
 * @deprecated Use semantic optic interfaces and definition channel settings.
 */
@Deprecated(forRemoval = false)
final class SightHints {
    record Result(AttachmentDef.Sight primary, List<AttachmentDef.Sight> alternates) {
    }

    private SightHints() {
    }

    static boolean has(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            return false;
        }
        for (JsonElement node : nodes) {
            JsonObject extras = node.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultSight")) {
                return true;
            }
        }
        return false;
    }

    static Result read(JsonObject gltf, ModelAnchors frames, AttachmentDef.Sight fallback) {
        if (fallback == null) {
            throw new IllegalArgumentException("sight hints require an attachment sight definition");
        }
        AttachmentDef.Sight primary = null;
        List<AttachmentDef.Sight> alternates = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonElement element : gltf.getAsJsonArray("nodes")) {
            JsonObject node = element.getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            JsonObject hint = extras == null ? null : extras.getAsJsonObject("mineassaultSight");
            if (hint == null) {
                continue;
            }
            String name = string(node, "name");
            String id = string(hint, "id");
            if (!ids.add(id) || !frames.has(name) || node.has("mesh")
                    || !Float.isFinite(frames.require(name).determinant3x3())
                    || Math.abs(frames.require(name).determinant3x3()) < 1e-8F) {
                throw new IllegalArgumentException("invalid or duplicate sight hint " + id + " on " + name);
            }
            boolean main = "primary".equals(string(hint, "role"));
            if (!main && !"alternate".equals(string(hint, "role"))) {
                throw new IllegalArgumentException("sight " + id + ": role must be primary or alternate");
            }
            boolean pip = hint.has("pip") && hint.get("pip").getAsBoolean();
            List<Float> zoom = new ArrayList<>();
            JsonArray values = hint.getAsJsonArray("zoom");
            if (values == null || values.isEmpty()) {
                throw new IllegalArgumentException("sight " + id + ": zoom needs at least one value");
            }
            for (JsonElement value : values) {
                float z = value.getAsFloat();
                if (!Float.isFinite(z) || z < 1) {
                    throw new IllegalArgumentException("sight " + id + ": zoom must be >= 1");
                }
                zoom.add(z);
            }
            String lens = string(hint, "lensNode");
            if (!frames.has(lens)) {
                throw new IllegalArgumentException("sight " + id + ": missing lensNode " + lens);
            }
            ResourceLocation reticle = hint.has("reticle")
                    ? ResourceLocation.parse(string(hint, "reticle")) : main ? fallback.reticle() : null;
            float size = hint.has("reticleSize") ? hint.get("reticleSize").getAsFloat()
                    : fallback.reticleSize();
            if (!Float.isFinite(size) || size <= 0) {
                throw new IllegalArgumentException("sight " + id + ": invalid reticleSize");
            }
            float errorYaw = 0, errorPitch = 0;
            if (hint.has("misalignment")) {
                JsonArray error = hint.getAsJsonArray("misalignment");
                if (error == null || error.size() != 2) {
                    throw new IllegalArgumentException("sight " + id + ": misalignment needs [yaw, pitch]");
                }
                errorYaw = error.get(0).getAsFloat();
                errorPitch = error.get(1).getAsFloat();
                if (!Float.isFinite(errorYaw) || !Float.isFinite(errorPitch)
                        || Math.abs(errorYaw) > SightDynamics.MAX_STATIC_DEG
                        || Math.abs(errorPitch) > SightDynamics.MAX_STATIC_DEG) {
                    throw new IllegalArgumentException("sight " + id + ": misalignment exceeds "
                            + SightDynamics.MAX_STATIC_DEG + " degrees");
                }
            }
            AttachmentDef.Sight sight = new AttachmentDef.Sight(List.copyOf(zoom), pip, name, lens, reticle,
                    main ? fallback.mask() : null, main ? fallback.height() : 0,
                    fallback.zeros(), main ? fallback.eyeRelief() : null, size, fallback.reticleColor(),
                    errorYaw, errorPitch);
            if (main) {
                if (primary != null) {
                    throw new IllegalArgumentException("more than one primary sight hint");
                }
                primary = sight;
            } else {
                alternates.add(sight);
            }
        }
        if (primary == null || alternates.isEmpty() || alternates.size() > 15) {
            throw new IllegalArgumentException("sight hints need one primary and 1..15 alternate channels");
        }
        return new Result(primary, List.copyOf(alternates));
    }

    private static String string(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.get(key).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("sight hint missing string " + key);
        }
        return o.get(key).getAsString();
    }
}
