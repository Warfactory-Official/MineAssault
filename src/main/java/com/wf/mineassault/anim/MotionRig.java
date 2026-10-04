package com.wf.mineassault.anim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.wf.mineassault.pack.ModelAnchors;
import org.joml.Matrix4f;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Canonical-frame motion channels in the reference rig, addressed by authored role metadata. */
public final class MotionRig {
    public static final String CANONICAL_FRAME = "mineassault-v1";
    private final Map<MotionChannel, RigNode> channels;

    private MotionRig(Map<MotionChannel, RigNode> channels) {
        this.channels = Collections.unmodifiableMap(new EnumMap<>(channels));
    }

    public Map<MotionChannel, RigNode> channels() { return channels; }

    public RigNode require(MotionChannel channel) {
        RigNode node = channels.get(channel);
        if (node == null) throw new IllegalArgumentException("missing motion channel " + channel.key());
        return node;
    }

    public static boolean hasMetadata(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) return false;
        for (JsonElement element : nodes) {
            JsonObject extras = element.getAsJsonObject().getAsJsonObject("extras");
            if (extras != null && extras.has("mineassaultMotionChannel")) return true;
        }
        return false;
    }

    public static MotionRig read(JsonObject gltf, ModelAnchors frames) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) throw new IllegalArgumentException("motion glTF has no nodes");
        JsonObject rootExtras = gltf.getAsJsonObject("extras");
        JsonObject normalization = rootExtras == null ? null
                : rootExtras.getAsJsonObject("mineassaultMotionNormalization");
        JsonElement canonicalFrame = normalization == null ? null : normalization.get("canonicalFrame");
        if (canonicalFrame == null || !canonicalFrame.isJsonPrimitive()
                || !canonicalFrame.getAsJsonPrimitive().isString()
                || !CANONICAL_FRAME.equals(canonicalFrame.getAsString())) {
            throw new IllegalArgumentException("motion asset must be normalized to " + CANONICAL_FRAME);
        }
        EnumMap<MotionChannel, RigNode> channels = new EnumMap<>(MotionChannel.class);
        for (int slot = 0; slot < nodes.size(); slot++) {
            JsonObject node = nodes.get(slot).getAsJsonObject();
            JsonObject extras = node.getAsJsonObject("extras");
            if (extras == null || !extras.has("mineassaultMotionChannel")) continue;
            JsonElement raw = extras.get("mineassaultMotionChannel");
            if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("mineassaultMotionChannel must be a string");
            }
            MotionChannel channel = MotionChannel.fromKey(raw.getAsString());
            if (node.has("mesh")) {
                throw new IllegalArgumentException("motion channel " + channel.key() + " must be meshless");
            }
            String name = node.has("name") ? node.get("name").getAsString() : "node " + slot;
            ModelAnchors.NodeFrame source = frames.node(slot);
            Matrix4f reference = source.reference();
            validateRigid(reference, "motion channel " + channel.key());
            if (source.parent() >= 0 || !identity(reference)) {
                throw new IllegalArgumentException("motion channel " + channel.key()
                        + " must be a top-level identity frame; channel deltas use canonical model axes");
            }
            RigNode value = new RigNode(RigRole.ROOT, name, slot, source.parent(), source.local(), reference,
                    node.has("mesh"));
            if (channels.putIfAbsent(channel, value) != null) {
                throw new IllegalArgumentException("duplicate motion channel " + channel.key());
            }
        }
        if (channels.isEmpty()) throw new IllegalArgumentException("motion model has no MineAssault channels");
        return new MotionRig(channels);
    }

    static void validateRigid(Matrix4f frame, String label) {
        float x = (float) Math.sqrt(frame.m00() * frame.m00() + frame.m01() * frame.m01() + frame.m02() * frame.m02());
        float y = (float) Math.sqrt(frame.m10() * frame.m10() + frame.m11() * frame.m11() + frame.m12() * frame.m12());
        float z = (float) Math.sqrt(frame.m20() * frame.m20() + frame.m21() * frame.m21() + frame.m22() * frame.m22());
        float determinant = frame.determinant3x3();
        if (!Float.isFinite(determinant) || Math.abs(determinant) < 1e-8F || x < 1e-6F || y < 1e-6F || z < 1e-6F) {
            throw new IllegalArgumentException(label + " has a degenerate frame");
        }
        if (Math.abs(x-y) > 1e-4F * Math.max(x,y) || Math.abs(x-z) > 1e-4F * Math.max(x,z)) {
            throw new IllegalArgumentException(label + " needs nonzero uniform scale");
        }
        float xy = frame.m00()*frame.m10() + frame.m01()*frame.m11() + frame.m02()*frame.m12();
        float xz = frame.m00()*frame.m20() + frame.m01()*frame.m21() + frame.m02()*frame.m22();
        float yz = frame.m10()*frame.m20() + frame.m11()*frame.m21() + frame.m12()*frame.m22();
        if (Math.abs(xy) > 1e-4F*x*y || Math.abs(xz) > 1e-4F*x*z || Math.abs(yz) > 1e-4F*y*z) {
            throw new IllegalArgumentException(label + " axes are not orthogonal");
        }
    }

    private static boolean identity(Matrix4f frame) {
        float[] values = new float[16];
        frame.get(values);
        for (int i = 0; i < values.length; i++) {
            float expected = i == 0 || i == 5 || i == 10 || i == 15 ? 1 : 0;
            if (Math.abs(values[i] - expected) > 1e-5F) return false;
        }
        return true;
    }
}
