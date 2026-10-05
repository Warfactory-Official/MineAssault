package com.wf.mineassault.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.ModelFrames;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Target-side motion frames: {@code weapon} = node the motion poses; hand channels = its direct children (posed hand
 * goals). Contacts = the model's semantic roles.
 */
public final class MotionTargetRig {
    private final Map<MotionChannel, RigNode> channels;

    private MotionTargetRig(Map<MotionChannel, RigNode> channels) {
        this.channels = Collections.unmodifiableMap(new EnumMap<>(channels));
    }

    public Map<MotionChannel, RigNode> channels() { return channels; }

    public RigNode get(MotionChannel channel) { return channels.get(channel); }

    public static boolean hasMetadata(JsonObject gltf) {
        return MotionRig.hasExtra(gltf, "mineassaultMotionTarget");
    }

    public static MotionTargetRig read(JsonObject gltf, ModelFrames frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        EnumMap<MotionChannel, RigNode> channels = new EnumMap<>(MotionChannel.class);
        for (int slot = 0; nodes != null && slot < nodes.size(); slot++) {
            JsonObject node = nodes.get(slot).getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras == null) continue;
            if (!extras.has("mineassaultMotionTarget")) continue;
            String label = "motion target " + MotionRig.string(extras, "mineassaultMotionTarget");
            if (node.has("mesh")) throw new IllegalArgumentException(label + " must be meshless");
            String name = node.has("name") ? node.get("name").getAsString() : "node " + slot;
            ModelFrames.NodeFrame source = frames.node(slot);
            MotionRig.validateRigid(source.reference(), label);
            MotionChannel key = MotionChannel.fromKey(MotionRig.string(extras, "mineassaultMotionTarget"));
            if (channels.putIfAbsent(key, new RigNode(RigRole.ROOT, name, slot, source.parent(), source.local(),
                    source.reference(), false)) != null) {
                throw new IllegalArgumentException("duplicate motion target " + key.key());
            }
        }
        RigNode weapon = channels.get(MotionChannel.WEAPON);
        if (weapon == null) throw new IllegalArgumentException("motion targets need a weapon frame");
        channels.forEach((key, node) -> {
            if (key != MotionChannel.WEAPON && node.parentSlot() != weapon.nodeSlot()) {
                throw new IllegalArgumentException("motion target " + key.key() + " must be a child of the weapon frame");
            }
        });
        return new MotionTargetRig(channels);
    }
}
