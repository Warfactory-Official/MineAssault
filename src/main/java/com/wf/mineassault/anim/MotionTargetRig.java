package com.wf.mineassault.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.ModelAnchors;
import org.joml.Matrix4f;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Target-side channel sockets in a model that opts into reusable authored motions. */
public final class MotionTargetRig {
    private final Map<MotionChannel, RigNode> channels;

    private MotionTargetRig(Map<MotionChannel, RigNode> channels) {
        EnumMap<MotionChannel, RigNode> copy = new EnumMap<>(MotionChannel.class);
        copy.putAll(channels);
        this.channels = Collections.unmodifiableMap(copy);
    }

    public Map<MotionChannel, RigNode> channels() { return channels; }

    public RigNode get(MotionChannel channel) { return channels.get(channel); }

    public static boolean hasMetadata(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) return false;
        for (JsonElement element : nodes) {
            JsonObject extras = element.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultMotionTarget")) return true;
        }
        return false;
    }

    public static MotionTargetRig read(JsonObject gltf, ModelAnchors frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) return new MotionTargetRig(Map.of());
        EnumMap<MotionChannel, RigNode> channels = new EnumMap<>(MotionChannel.class);
        for (int slot = 0; slot < nodes.size(); slot++) {
            JsonObject node = nodes.get(slot).getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras == null || !extras.has("mineassaultMotionTarget")) continue;
            JsonElement raw = extras.get("mineassaultMotionTarget");
            if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("mineassaultMotionTarget must be a string");
            }
            MotionChannel channel = MotionChannel.fromKey(raw.getAsString());
            if (node.has("mesh")) {
                throw new IllegalArgumentException("motion target " + channel.key() + " must be meshless");
            }
            String name = node.has("name") ? node.get("name").getAsString() : "node " + slot;
            ModelAnchors.NodeFrame source = frames.node(slot);
            Matrix4f reference = source.reference();
            MotionRig.validateRigid(reference, "motion target " + channel.key());
            RigNode value = new RigNode(RigRole.ROOT, name, slot, source.parent(), source.local(), reference,
                    node.has("mesh"));
            if (channels.putIfAbsent(channel, value) != null) {
                throw new IllegalArgumentException("duplicate motion target " + channel.key());
            }
        }
        return new MotionTargetRig(channels);
    }
}
