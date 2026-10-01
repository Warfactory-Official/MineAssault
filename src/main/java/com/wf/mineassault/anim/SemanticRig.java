package com.wf.mineassault.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.ModelAnchors;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.EnumMap;
import java.util.Map;

/** Explicit glTF role assignments. Node names are retained for diagnostics, never inferred as roles. */
public final class SemanticRig {
    private final Map<RigRole, RigNode> roles;

    private SemanticRig(Map<RigRole, RigNode> roles) {
        this.roles = Map.copyOf(roles);
    }

    public boolean isEmpty() {
        return roles.isEmpty();
    }

    public boolean has(RigRole role) {
        return roles.containsKey(role);
    }

    @Nullable
    public RigNode get(RigRole role) {
        return roles.get(role);
    }

    public RigNode require(RigRole role) {
        RigNode node = get(role);
        if (node == null) {
            throw new IllegalArgumentException("missing semantic rig role " + role.key());
        }
        return node;
    }

    /** Any role marks this model as canonical for capability validation. */
    public static boolean hasMetadata(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            return false;
        }
        for (JsonElement e : nodes) {
            JsonObject extras = e.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultRole")) {
                return true;
            }
        }
        return false;
    }

    public static SemanticRig read(JsonObject gltf, ModelAnchors frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            throw new IllegalArgumentException("glTF has no nodes");
        }
        Map<RigRole, RigNode> roles = new EnumMap<>(RigRole.class);
        for (JsonElement e : nodes) {
            JsonObject node = e.getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras == null || !extras.has("mineassaultRole")) {
                continue;
            }
            JsonElement raw = extras.get("mineassaultRole");
            if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("mineassaultRole must be a string");
            }
            RigRole role = RigRole.fromKey(raw.getAsString());
            if (!node.has("name") || !node.get("name").isJsonPrimitive()
                    || !node.get("name").getAsJsonPrimitive().isString()
                    || node.get("name").getAsString().isBlank()) {
                throw new IllegalArgumentException("role " + role.key() + " needs a named glTF node");
            }
            String name = node.get("name").getAsString();
            Matrix4f frame = frames.require(name);
            float det = frame.determinant3x3();
            if (!Float.isFinite(det) || Math.abs(det) < 1e-8F) {
                throw new IllegalArgumentException("role " + role.key() + " has a degenerate frame on " + name);
            }
            RigNode prev = roles.putIfAbsent(role, new RigNode(role, name, frame, node.has("mesh")));
            if (prev != null) {
                throw new IllegalArgumentException("duplicate rig role " + role.key() + " on "
                        + prev.gltfNodeName() + " and " + name);
            }
        }
        return new SemanticRig(roles);
    }
}
