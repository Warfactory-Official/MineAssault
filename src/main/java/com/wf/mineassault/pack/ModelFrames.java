package com.wf.mineassault.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.joml.Quaternionf;

/** Rest-pose glTF node frames by slot, model units. Duplicate node names rejected (JSON node references). */
public final class ModelFrames {
    private final List<NodeFrame> nodes;

    /** Resolved glTF slot and its local/reference transforms. Matrices are copied on ingress and access. */
    public record NodeFrame(int slot, int parent, @Nullable String name, Matrix4f local, Matrix4f reference) {
        public NodeFrame {
            local = new Matrix4f(local);
            reference = new Matrix4f(reference);
        }

        @Override public Matrix4f local() { return new Matrix4f(local); }
        @Override public Matrix4f reference() { return new Matrix4f(reference); }
    }

    private ModelFrames(List<NodeFrame> nodes) {
        this.nodes = List.copyOf(nodes);
    }

    public NodeFrame node(int slot) {
        return nodes.get(slot);
    }

    public int nodeCount() {
        return nodes.size();
    }

    /** Aim frame through two authored points; rear supplies roll/up, front supplies the actual sight direction. */
    public static Matrix4f lineFrame(Matrix4fc rear, Matrix4fc front, Matrix4f out) {
        Vector3f p = rear.getTranslation(new Vector3f());
        Vector3f z = front.getTranslation(new Vector3f()).sub(p);
        if (z.lengthSquared() < 1e-8F) {
            throw new IllegalArgumentException("sight frames coincide");
        }
        z.normalize().negate();
        Vector3f y = rear.transformDirection(new Vector3f(0, 1, 0));
        y.fma(-y.dot(z), z);
        if (y.lengthSquared() < 1e-8F) {
            throw new IllegalArgumentException("sight up is parallel to its line");
        }
        y.normalize();
        Vector3f x = new Vector3f(y).cross(z).normalize();
        return out.set(x.x, x.y, x.z, 0, y.x, y.y, y.z, 0,
                z.x, z.y, z.z, 0, p.x, p.y, p.z, 1);
    }

    public static ModelFrames read(JsonObject gltf) {
        JsonArray nodes = gltf.getAsJsonArray("nodes");
        if (nodes == null) {
            throw new IllegalArgumentException("glTF has no nodes");
        }
        int[] parent = new int[nodes.size()];
        Arrays.fill(parent, -1);
        for (int i = 0; i < nodes.size(); i++) {
            JsonObject node = nodes.get(i).getAsJsonObject();
            JsonArray children = node.getAsJsonArray("children");
            if (children == null) {
                continue;
            }
            for (JsonElement child : children) {
                int j = child.getAsInt();
                if (j < 0 || j >= nodes.size() || parent[j] >= 0) {
                    throw new IllegalArgumentException("invalid glTF node parent at " + i + " -> " + j);
                }
                parent[j] = i;
            }
        }
        Matrix4f[] world = new Matrix4f[nodes.size()];
        Matrix4f[] local = new Matrix4f[nodes.size()];
        Set<String> names = new HashSet<>();
        List<NodeFrame> resolved = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            local[i] = local(nodes.get(i).getAsJsonObject());
        }
        for (int i = 0; i < nodes.size(); i++) {
            Matrix4f m = world(i, parent, local, world, new HashSet<>());
            JsonObject node = nodes.get(i).getAsJsonObject();
            if (node.has("name") && !names.add(node.get("name").getAsString())) {
                throw new IllegalArgumentException("duplicate glTF node " + node.get("name").getAsString());
            }
            resolved.add(new NodeFrame(i, parent[i], node.has("name") ? node.get("name").getAsString() : null,
                    local[i], m));
        }
        return new ModelFrames(resolved);
    }

    private static Matrix4f local(JsonObject n) {
        if (n.has("matrix")) {
            if (n.has("translation") || n.has("rotation") || n.has("scale")) {
                throw new IllegalArgumentException("glTF node cannot define matrix and TRS together");
            }
            return new Matrix4f().set(values(n.getAsJsonArray("matrix"), 16, null));
        }
        float[] t = values(n.getAsJsonArray("translation"), 3, new float[]{0, 0, 0});
        float[] r = values(n.getAsJsonArray("rotation"), 4, new float[]{0, 0, 0, 1});
        float[] s = values(n.getAsJsonArray("scale"), 3, new float[]{1, 1, 1});
        float q2 = r[0] * r[0] + r[1] * r[1] + r[2] * r[2] + r[3] * r[3];
        if (!Float.isFinite(q2) || q2 < 1e-12F) {
            throw new IllegalArgumentException("glTF node rotation is degenerate");
        }
        return new Matrix4f().translation(t[0], t[1], t[2])
                .rotate(new Quaternionf(r[0], r[1], r[2], r[3]).normalize())
                .scale(s[0], s[1], s[2]);
    }

    private static Matrix4f world(int i, int[] parent, Matrix4f[] local, Matrix4f[] world, Set<Integer> path) {
        if (world[i] != null) {
            return world[i];
        }
        if (!path.add(i)) {
            throw new IllegalArgumentException("glTF node cycle at " + i);
        }
        Matrix4f m = new Matrix4f(local[i]);
        if (parent[i] >= 0) {
            m = new Matrix4f(world(parent[i], parent, local, world, path)).mul(m);
        }
        path.remove(i);
        return world[i] = m;
    }

    private static float[] values(@Nullable JsonArray a, int n, @Nullable float[] fallback) {
        if (a == null) {
            if (fallback == null) {
                throw new IllegalArgumentException("missing glTF node matrix");
            }
            return fallback;
        }
        if (a.size() != n) {
            throw new IllegalArgumentException("glTF node vector length " + a.size() + " != " + n);
        }
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            out[i] = a.get(i).getAsFloat();
            if (!Float.isFinite(out[i])) {
                throw new IllegalArgumentException("non-finite glTF node transform");
            }
        }
        return out;
    }
}
