package com.wf.mineassault.client.view;

import com.wf.gemrender.gltf.NodeTable;

/**
 * Crossfade of two GemRender {@code NodeTable} states: T/S lerp, R slerp (shortest arc), morph weights lerp.
 * Constants inline at compile time => no GemRender class load (JUnit runs without it).
 */
public final class PoseBlend {
    static final int STRIDE = NodeTable.TRS_STRIDE;
    static final int T = NodeTable.TRANSLATION;
    static final int R = NodeTable.ROTATION;
    static final int S = NodeTable.SCALE;

    private PoseBlend() {
    }

    /** {@code out = from * (1 - w) + to * w}; {@code out} may alias either input. */
    public static void blend(float[] from, float[] to, float w, int nodeCount, int floats, float[] out) {
        float iw = 1 - w;
        for (int n = 0; n < nodeCount; n++) {
            int b = n * STRIDE;
            for (int k = 0; k < 3; k++) {
                out[b + T + k] = from[b + T + k] * iw + to[b + T + k] * w;
                out[b + S + k] = from[b + S + k] * iw + to[b + S + k] * w;
            }
            slerp(from, to, b + R, w, out);
        }
        for (int i = nodeCount * STRIDE; i < floats; i++) {
            out[i] = from[i] * iw + to[i] * w;
        }
    }

    static void slerp(float[] a, float[] b, int o, float w, float[] out) {
        float ax = a[o], ay = a[o + 1], az = a[o + 2], aw = a[o + 3];
        float bx = b[o], by = b[o + 1], bz = b[o + 2], bw = b[o + 3];
        float dot = ax * bx + ay * by + az * bz + aw * bw;
        if (dot < 0) {
            dot = -dot;
            bx = -bx;
            by = -by;
            bz = -bz;
            bw = -bw;
        }
        float s0;
        float s1;
        if (dot > 0.9995F) {
            s0 = 1 - w;
            s1 = w;
        } else {
            double th = Math.acos(dot);
            double inv = 1 / Math.sin(th);
            s0 = (float) (Math.sin((1 - w) * th) * inv);
            s1 = (float) (Math.sin(w * th) * inv);
        }
        float x = ax * s0 + bx * s1, y = ay * s0 + by * s1, z = az * s0 + bz * s1, qw = aw * s0 + bw * s1;
        float len = (float) Math.sqrt(x * x + y * y + z * z + qw * qw);
        out[o] = x / len;
        out[o + 1] = y / len;
        out[o + 2] = z / len;
        out[o + 3] = qw / len;
    }
}
