package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfMesh;
import com.wf.gemrender.gltf.MeshGeometry;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.BoneAttributeCodec;
import dev.engine_room.flywheel.api.model.Model;
import org.joml.Matrix4fc;

import java.util.Arrays;

/**
 * Drawn triangles (gun body + mounted attachments, reference pose, CPU-skinned) in the full-ADS eye frame (eye space,
 * m), collected by {@link #add}, then measured: line-of-sight tube ({@link WeaponPose#LOS_RADIUS}) clearance, centre
 * ray blockers, visible near-plane cuts. Arm / hand / magazine / effect nodes ({@link GunRig#NOT_BODY}), hidden and
 * zero-scaled joints left out. Not thread-safe.
 */
final class SightClearance {
    private static final int MAX = 16;
    private final float[] ax = new float[MAX], ay = new float[MAX], az = new float[MAX];
    private final float[] bx = new float[MAX], by = new float[MAX], bz = new float[MAX];
    private int n;
    private final float[] v = new float[9];
    private float[] tris = new float[9 * 1024];
    private int count;
    /** Tube triangles of the last {@link #clearance}. */
    int tube;

    void begin() {
        count = 0;
    }

    int triangles() {
        return count;
    }

    /**
     * Triangles of {@code model} posed by {@code palette} under {@code eye} (model -> eye space, m); {@code hidden}
     * node slots and {@link GunRig#NOT_BODY} nodes skipped.
     */
    void add(GemRenderGltfModel model, Matrix4fc[] palette, Matrix4fc eye, int[] hidden, int hiddenCount) {
        boolean[] skip = skipped(model, model.layout().nodeTable(), hidden, hiddenCount);
        for (Model.ConfiguredMesh c : model.model().meshes()) {
            if (!(c.mesh() instanceof GltfMesh gm)) {
                continue;
            }
            MeshGeometry g = gm.geometry();
            float[] pos = new float[g.vertexCount() * 3];
            boolean[] out = new boolean[g.vertexCount()];
            for (int i = 0; i < g.vertexCount(); i++) {
                out[i] = !skin(g, i, palette, eye, skip, pos);
            }
            for (int t = 0; t + 2 < g.indexCount(); t += 3) {
                int i0 = g.index(t), i1 = g.index(t + 1), i2 = g.index(t + 2);
                if (out[i0] || out[i1] || out[i2]) {
                    continue;
                }
                System.arraycopy(pos, i0 * 3, v, 0, 3);
                System.arraycopy(pos, i1 * 3, v, 3, 3);
                System.arraycopy(pos, i2 * 3, v, 6, 3);
                triangle(v);
            }
        }
    }

    /** Eye-space triangle {@code {x0, y0, z0, x1, ..}}. */
    void triangle(float[] tri) {
        if ((count + 1) * 9 > tris.length) {
            tris = Arrays.copyOf(tris, tris.length * 2);
        }
        System.arraycopy(tri, 0, tris, count++ * 9, 9);
    }

    /** Slots to skip by palette index: node slots + skin entries mapped to their joint node. */
    private static boolean[] skipped(GemRenderGltfModel model, NodeTable table, int[] hidden, int hiddenCount) {
        int nodes = table.nodeCount();
        boolean[] node = new boolean[nodes];
        for (int i = 0; i < nodes; i++) {
            node[i] = GunRig.NOT_BODY.matcher(table.nodeName(i)).matches();
        }
        for (int i = 0; i < hiddenCount; i++) {
            if (hidden[i] >= 0 && hidden[i] < nodes) {
                node[hidden[i]] = true;
            }
        }
        boolean[] out = new boolean[model.layout().size()];
        System.arraycopy(node, 0, out, 0, nodes);
        for (var b : model.layout().skins()) {
            for (int j = 0; j < b.jointSlots().length; j++) {
                out[b.base() + j] = node[b.jointSlots()[j]];
            }
        }
        return out;
    }

    /**
     * Vertex {@code i} skinned ({@code sum w_k palette[j_k] p}) under {@code eye} -> {@code pos[3i..]}; false =>
     * skipped (dominant joint skipped, or a zero-scaled joint: hidden node).
     */
    private static boolean skin(MeshGeometry g, int i, Matrix4fc[] palette, Matrix4fc eye, boolean[] skip,
                                float[] pos) {
        int packed = g.packedJoints(i);
        float x = g.position(i, 0), y = g.position(i, 1), z = g.position(i, 2);
        float sx = 0, sy = 0, sz = 0, best = -1;
        boolean keep = true;
        for (int k = 0; k < BoneAttributeCodec.INFLUENCES; k++) {
            float w = (int) (g.weightChannel(i, k) * 255) / 255F;
            if (w <= 0) {
                continue;
            }
            int j = BoneAttributeCodec.unpackJoint(packed, k);
            Matrix4fc p = palette[j];
            if (w > best) {
                best = w;
                keep = !skip[j] && Math.abs(p.determinant3x3()) > 1e-12F;
            }
            sx += w * (p.m00() * x + p.m10() * y + p.m20() * z + p.m30());
            sy += w * (p.m01() * x + p.m11() * y + p.m21() * z + p.m31());
            sz += w * (p.m02() * x + p.m12() * y + p.m22() * z + p.m32());
        }
        pos[i * 3] = eye.m00() * sx + eye.m10() * sy + eye.m20() * sz + eye.m30();
        pos[i * 3 + 1] = eye.m01() * sx + eye.m11() * sy + eye.m21() * sz + eye.m31();
        pos[i * 3 + 2] = eye.m02() * sx + eye.m12() * sy + eye.m22() * sz + eye.m32();
        return keep;
    }

    /**
     * Farthest depth (m) where the centre ray (line of sight) meets a triangle within {@code limit}; 0 none. There =>
     * sight picture covered unless cut.
     */
    float block(float limit) {
        float far = 0;
        for (int t = 0; t < count; t++) {
            int o = t * 9;
            float x0 = tris[o], y0 = tris[o + 1], x1 = tris[o + 3], y1 = tris[o + 4], x2 = tris[o + 6];
            float y2 = tris[o + 7];
            float d = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
            if (Math.abs(d) < 1e-14F) {
                continue;
            }
            float a = (x1 * y2 - x2 * y1) / d, b = (x2 * y0 - x0 * y2) / d, c = 1 - a - b;
            if (a < 0 || b < 0 || c < 0) {
                continue;
            }
            float depth = -(a * tris[o + 2] + b * tris[o + 5] + c * tris[o + 8]);
            if (depth > 0 && depth <= limit) {
                far = Math.max(far, depth);
            }
        }
        return far;
    }

    /**
     * Nearest depth inside the tube in front of the eye (m, eye space {@code -z}; +inf none), parts nearer than
     * {@code cut} (cut away) left out.
     */
    float clearance(float cut) {
        float near = Float.POSITIVE_INFINITY;
        tube = 0;
        for (int t = 0; t < count; t++) {
            tube(t);
            clip(0, 0, 1, -cut);
            if (n > 0) {
                tube++;
                for (int i = 0; i < n; i++) {
                    near = Math.min(near, -az[i]);
                }
            }
        }
        return near;
    }

    /**
     * Nearest distance behind the eye inside the tube, m (+inf none): a push beyond it brings that geometry in front
     * of the eye (MW eye inside a receiver extending back: blockade MG13 0.166 m => wall over the sight).
     */
    float behind() {
        float near = Float.POSITIVE_INFINITY;
        for (int t = 0; t < count; t++) {
            tube(t);
            clip(0, 0, -1, 0);
            for (int i = 0; i < n; i++) {
                near = Math.min(near, az[i]);
            }
        }
        return near;
    }

    private void tube(int t) {
        load(t);
        clip(1, 0, 0, WeaponPose.LOS_RADIUS);
        clip(-1, 0, 0, WeaponPose.LOS_RADIUS);
        clip(0, 1, 0, WeaponPose.LOS_RADIUS);
        clip(0, -1, 0, WeaponPose.LOS_RADIUS);
    }

    /**
     * Triangles with a part in the view frustum ({@code tanX} x {@code tanY}) between the eye and {@code near}, the
     * set pushed {@code dz} away.
     */
    int cuts(float dz, float near, float tanX, float tanY) {
        int k = 0;
        for (int t = 0; t < count; t++) {
            load(t);
            for (int i = 0; i < n; i++) {
                az[i] -= dz;
            }
            clip(0, 0, 1, -1e-6F);
            clip(0, 0, -1, near);
            clip(1, 0, tanX, 0);
            clip(-1, 0, tanX, 0);
            clip(0, 1, tanY, 0);
            clip(0, -1, tanY, 0);
            if (n > 0) {
                k++;
            }
        }
        return k;
    }

    private void load(int t) {
        n = 3;
        for (int i = 0; i < 3; i++) {
            ax[i] = tris[t * 9 + i * 3];
            ay[i] = tris[t * 9 + i * 3 + 1];
            az[i] = tris[t * 9 + i * 3 + 2];
        }
    }

    /** Sutherland-Hodgman against {@code a x + b y + c z <= d}. */
    private void clip(float a, float b, float c, float d) {
        if (n == 0) {
            return;
        }
        int k = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float si = a * ax[i] + b * ay[i] + c * az[i] - d, sj = a * ax[j] + b * ay[j] + c * az[j] - d;
            if (si <= 0 && k < MAX) {
                bx[k] = ax[i];
                by[k] = ay[i];
                bz[k++] = az[i];
            }
            if ((si < 0) != (sj < 0) && si != sj && k < MAX) {
                float t = si / (si - sj);
                bx[k] = ax[i] + (ax[j] - ax[i]) * t;
                by[k] = ay[i] + (ay[j] - ay[i]) * t;
                bz[k++] = az[i] + (az[j] - az[i]) * t;
            }
        }
        n = k;
        System.arraycopy(bx, 0, ax, 0, k);
        System.arraycopy(by, 0, ay, 0, k);
        System.arraycopy(bz, 0, az, 0, k);
    }
}
