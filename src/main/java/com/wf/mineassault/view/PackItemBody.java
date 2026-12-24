package com.wf.mineassault.view;

import com.wf.gemrender.gltf.skin.SkinnedBounds;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.*;

/** Model-space boxes of a posed item: body (parked parts excluded), transformed box, GUI fit. Boxes = min xyz, max xyz. */
public final class PackItemBody {
    /** Cell fraction the body's longest side spans. */
    static final float GUI_FILL = 0.95F;

    private PackItemBody() {
    }

    /** Uniform scale putting {@code body}'s longest side at {@link #GUI_FILL} of the cell. */
    static float guiScale(float[] body) {
        float longest = Math.max(body[3] - body[0], Math.max(body[4] - body[1], body[5] - body[2]));
        return longest > 0 ? GUI_FILL / longest : 1;
    }

    /**
     * Posed boxes connected to the largest one (gaps under a quarter of its diagonal bridged) = the body; {@code out}
     * = its box (min xyz, max xyz). Returns the slots whose every box lies off the body (parked parts).
     */
    public static List<Integer> measure(SkinnedBounds b, Matrix4f[] palette, float[] out) {
        int n = b.size();
        float[][] lo = new float[n][3];
        float[][] hi = new float[n][3];
        float[] box = new float[6];
        Vector3f c = new Vector3f();
        int main = 0;
        float best = -1;
        for (int i = 0; i < n; i++) {
            Arrays.fill(lo[i], Float.POSITIVE_INFINITY);
            Arrays.fill(hi[i], Float.NEGATIVE_INFINITY);
            b.box(i, box);
            for (int k = 0; k < 8; k++) {
                palette[b.slot(i)].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                        box[(k & 4) != 0 ? 5 : 2], c);
                for (int a = 0; a < 3; a++) {
                    lo[i][a] = Math.min(lo[i][a], c.get(a));
                    hi[i][a] = Math.max(hi[i][a], c.get(a));
                }
            }
            float d = diag(lo[i], hi[i]);
            if (d > best) {
                best = d;
                main = i;
            }
        }
        float margin = best / 4;
        float[] ulo = lo[main].clone();
        float[] uhi = hi[main].clone();
        boolean[] in = new boolean[n];
        in[main] = true;
        for (boolean grew = true; grew; ) {
            grew = false;
            for (int i = 0; i < n; i++) {
                if (in[i] || diag(lo[i], hi[i]) < 1e-6F) {
                    continue;
                }
                boolean touches = true;
                for (int a = 0; a < 3; a++) {
                    touches &= lo[i][a] <= uhi[a] + margin && hi[i][a] >= ulo[a] - margin;
                }
                if (touches) {
                    in[i] = grew = true;
                    for (int a = 0; a < 3; a++) {
                        ulo[a] = Math.min(ulo[a], lo[i][a]);
                        uhi[a] = Math.max(uhi[a], hi[i][a]);
                    }
                }
            }
        }
        System.arraycopy(ulo, 0, out, 0, 3);
        System.arraycopy(uhi, 0, out, 3, 3);
        Set<Integer> onBody = new HashSet<>();
        Set<Integer> off = new TreeSet<>();
        for (int i = 0; i < n; i++) {
            if (in[i]) {
                onBody.add(b.slot(i));
            } else if (diag(lo[i], hi[i]) >= 1e-6F) {
                off.add(b.slot(i));
            }
        }
        off.removeAll(onBody);
        return new ArrayList<>(off);
    }

    private static float diag(float[] lo, float[] hi) {
        float x = hi[0] - lo[0];
        float y = hi[1] - lo[1];
        float z = hi[2] - lo[2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    /** {@code out} widened to the posed boxes of {@code b} through {@code at}; hidden (collapsed) parts left out. */
    static void grow(SkinnedBounds b, Matrix4f[] palette, Matrix4f at, float[] out) {
        float[] part = new float[6];
        for (int i = 0; i < b.size(); i++) {
            b.box(i, part);
            float[] seen = box(new Matrix4f(at).mul(palette[b.slot(i)]), part);
            if (seen[3] - seen[0] + seen[4] - seen[1] + seen[5] - seen[2] < 1e-5F) {
                continue;
            }
            for (int a = 0; a < 3; a++) {
                out[a] = Math.min(out[a], seen[a]);
                out[a + 3] = Math.max(out[a + 3], seen[a + 3]);
            }
        }
    }

    /** Axis-aligned box of {@code b} (min xyz, max xyz) through {@code m}. */
    public static float[] box(Matrix4f m, float[] b) {
        float[] out = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        Vector3f c = new Vector3f();
        for (int k = 0; k < 8; k++) {
            m.transformPosition(b[(k & 1) != 0 ? 3 : 0], b[(k & 2) != 0 ? 4 : 1], b[(k & 4) != 0 ? 5 : 2], c);
            for (int a = 0; a < 3; a++) {
                out[a] = Math.min(out[a], c.get(a));
                out[a + 3] = Math.max(out[a + 3], c.get(a));
            }
        }
        return out;
    }
}
