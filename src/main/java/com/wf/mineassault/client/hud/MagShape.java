package com.wf.mineassault.client.hud;

import com.wf.mineassault.pack.def.MagazineDef;
import org.joml.Vector2fc;

import java.util.IdentityHashMap;
import java.util.Map;

/** HUD magazine silhouettes: closed polygons in [0,1]^2, y up, flattened {@code x0,y0,x1,y1..}. */
public final class MagShape {
    /** Forward-curved box magazine. */
    public static final float[] BOX = {0.12F, 0, 0.66F, 0, 0.98F, 0.96F, 0.98F, 1, 0.34F, 1, 0.34F, 0.96F};
    /** Ammo can. */
    public static final float[] BELT = {0, 0, 1, 0, 1, 0.82F, 0.86F, 1, 0.14F, 1, 0, 0.82F};
    /** Tube / cylinder / launcher tube. */
    public static final float[] INTERNAL = {0.3F, 0, 0.7F, 0, 0.7F, 1, 0.3F, 1};
    public static final int STEPS = 10;

    private static final Map<MagazineDef, float[]> SHAPES = new IdentityHashMap<>();

    private MagShape() {
    }

    public static void clear() {
        SHAPES.clear();
    }

    public static float[] of(MagazineDef def) {
        return SHAPES.computeIfAbsent(def, d -> {
            if (d.hudShape().isEmpty()) {
                return d.feed() == MagazineDef.Feed.BELT ? BELT : BOX;
            }
            float[] out = new float[d.hudShape().size() * 2];
            for (int i = 0; i < d.hudShape().size(); i++) {
                Vector2fc v = d.hudShape().get(i);
                out[2 * i] = v.x();
                out[2 * i + 1] = v.y();
            }
            return out;
        });
    }

    /** Fill fraction in {@link #STEPS} steps; a non-empty feed never reads 0, a non-full one never 1. */
    public static float quantize(int rounds, int capacity) {
        if (rounds <= 0) {
            return 0;
        }
        if (rounds >= capacity) {
            return 1;
        }
        int q = Math.round((float) rounds * STEPS / capacity);
        return Math.min(Math.max(q, 1), STEPS - 1) / (float) STEPS;
    }

    /** {@code shape} into the GUI box {@code (x, y, w, h)}, y down; returns vertex count. */
    public static int toScreen(float[] shape, float x, float y, float w, float h, float[] out) {
        for (int i = 0; i < shape.length; i += 2) {
            out[i] = x + shape[i] * w;
            out[i + 1] = y + (1 - shape[i + 1]) * h;
        }
        return shape.length / 2;
    }

    /** Miter offset of {@code n} vertices outward by {@code d}; sharp-corner miter capped at ~2.8d. */
    public static void dilate(float[] pts, int n, float d, float[] out) {
        float area = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += pts[2 * i] * pts[2 * j + 1] - pts[2 * j] * pts[2 * i + 1];
        }
        float side = area > 0 ? -1 : 1;
        for (int i = 0; i < n; i++) {
            int a = (i + n - 1) % n;
            int b = (i + 1) % n;
            float e1x = pts[2 * i] - pts[2 * a];
            float e1y = pts[2 * i + 1] - pts[2 * a + 1];
            float e2x = pts[2 * b] - pts[2 * i];
            float e2y = pts[2 * b + 1] - pts[2 * i + 1];
            float l1 = (float) Math.sqrt(e1x * e1x + e1y * e1y);
            float l2 = (float) Math.sqrt(e2x * e2x + e2y * e2y);
            // Positive shoelace area => interior left of each edge => outward = right normal.
            float n1x = -side * e1y / l1;
            float n1y = side * e1x / l1;
            float n2x = -side * e2y / l2;
            float n2y = side * e2x / l2;
            float k = d / Math.max(0.25F, 1 + n1x * n2x + n1y * n2y);
            out[2 * i] = pts[2 * i] + (n1x + n2x) * k;
            out[2 * i + 1] = pts[2 * i + 1] + (n1y + n2y) * k;
        }
    }

    /**
     * Exact even-odd fill of {@code n} vertices as trapezoids between vertex heights, split at {@code cut}.
     * Writes {@code y0, y1, left(y0), left(y1), right(y0), right(y1)} per trapezoid; returns trapezoid count.
     * {@code ys}, {@code xs}: scratch, >= {@code n + 1} and {@code 3n} floats.
     */
    public static int bands(float[] pts, int n, float cut, float[] ys, float[] xs, float[] out) {
        int m = 0;
        for (int i = 0; i <= n; i++) {
            float y = i < n ? pts[2 * i + 1] : cut;
            int k = m;
            while (k > 0 && ys[k - 1] > y) {
                ys[k] = ys[k - 1];
                k--;
            }
            ys[k] = y;
            m++;
        }
        int q = 0;
        for (int b = 0; b + 1 < m; b++) {
            float y0 = ys[b];
            float y1 = ys[b + 1];
            if (y1 <= y0) {
                continue;
            }
            float mid = (y0 + y1) * 0.5F;
            int c = 0;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                float ay = pts[2 * i + 1];
                float by = pts[2 * j + 1];
                if ((ay <= mid) != (by <= mid)) {
                    float ax = pts[2 * i];
                    float slope = (pts[2 * j] - ax) / (by - ay);
                    float xm = ax + (mid - ay) * slope;
                    int k = c++;
                    while (k > 0 && xs[3 * (k - 1)] > xm) {
                        xs[3 * k] = xs[3 * (k - 1)];
                        xs[3 * k + 1] = xs[3 * (k - 1) + 1];
                        xs[3 * k + 2] = xs[3 * (k - 1) + 2];
                        k--;
                    }
                    xs[3 * k] = xm;
                    xs[3 * k + 1] = ax + (y0 - ay) * slope;
                    xs[3 * k + 2] = ax + (y1 - ay) * slope;
                }
            }
            for (int e = 0; e + 1 < c; e += 2) {
                out[6 * q] = y0;
                out[6 * q + 1] = y1;
                out[6 * q + 2] = xs[3 * e + 1];
                out[6 * q + 3] = xs[3 * e + 2];
                out[6 * q + 4] = xs[3 * (e + 1) + 1];
                out[6 * q + 5] = xs[3 * (e + 1) + 2];
                q++;
            }
        }
        return q;
    }
}
