package com.wf.mineassault.client;

import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.client.hud.MagShape;
import com.wf.mineassault.client.view.PoseBlend;
import com.wf.mineassault.client.view.ViewmodelMath;
import com.wf.mineassault.pack.def.GunAction;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PoseBlend, HUD silhouette, viewmodel projection math; GemRender-free. */
class ViewPureTest {
    static float[] node(float tx, Quaternionf r, float s) {
        return new float[]{tx, 0, 0, r.x, r.y, r.z, r.w, s, s, s, 0.25F};
    }

    @Test
    void blendLerpsTranslationScaleAndSlerpsRotation() {
        float[] a = node(0, new Quaternionf(), 1);
        float[] b = node(2, new Quaternionf().rotationY((float) Math.toRadians(90)), 3);
        b[10] = 0.75F;
        float[] out = new float[11];
        PoseBlend.blend(a, b, 0.5F, 1, 11, out);
        Quaternionf half = new Quaternionf().rotationY((float) Math.toRadians(45));
        assertArrayEquals(new float[]{1, 0, 0, half.x, half.y, half.z, half.w, 2, 2, 2, 0.5F}, out, 1e-5F);
    }

    @Test
    void blendTakesTheShortArc() {
        Quaternionf q = new Quaternionf().rotationY((float) Math.toRadians(80));
        float[] a = node(0, new Quaternionf(), 1);
        float[] b = node(0, new Quaternionf(-q.x, -q.y, -q.z, -q.w), 1);
        float[] out = new float[11];
        PoseBlend.blend(a, b, 0.5F, 1, 10, out);
        Quaternionf got = new Quaternionf(out[3], out[4], out[5], out[6]);
        assertEquals(Math.toRadians(40), got.angle(), 1e-4, "-q is q; lerping through 180 would be wrong");
    }

    @Test
    void quantizeIsCoarseAndNeverLiesAboutEmptyOrFull() {
        assertEquals(0, MagShape.quantize(0, 30));
        assertEquals(0.1F, MagShape.quantize(1, 30), 1e-6, "one round still shows");
        assertEquals(0.5F, MagShape.quantize(15, 30), 1e-6);
        assertEquals(0.5F, MagShape.quantize(16, 30), 1e-6, "no exact count");
        assertEquals(0.9F, MagShape.quantize(29, 30), 1e-6, "not full until full");
        assertEquals(1, MagShape.quantize(30, 30));
    }

    static float shoelace(float[] p, int n) {
        float a = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            a += p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1];
        }
        return Math.abs(a) / 2;
    }

    static float trapArea(float[] t, int q, float yFrom, float yTo) {
        float a = 0;
        for (int i = 0; i < q; i++) {
            if (t[6 * i] >= yFrom && t[6 * i + 1] <= yTo) {
                float h = t[6 * i + 1] - t[6 * i];
                a += h * ((t[6 * i + 4] - t[6 * i + 2]) + (t[6 * i + 5] - t[6 * i + 3])) / 2;
            }
        }
        return a;
    }

    @Test
    void bandsCoverTheExactPolygonSplitAtTheFillLine() {
        float[] pts = new float[12];
        int n = MagShape.toScreen(MagShape.BOX, 100, 50, 26, 44, pts);
        float[] ys = new float[n + 1];
        float[] xs = new float[3 * n];
        float[] out = new float[6 * n * n];
        float cut = 50 + 0.4F * 44;
        int q = MagShape.bands(pts, n, cut, ys, xs, out);
        assertEquals(shoelace(pts, n), trapArea(out, q, 0, 1000), 1e-3, "exact area, 4% lip kept");
        assertTrue(q <= n + 1, "one trapezoid per band, not per pixel row: " + q);
        boolean split = false;
        for (int i = 0; i < q; i++) {
            assertTrue(out[6 * i + 1] <= cut || out[6 * i] >= cut, "no band straddles the fill line");
            split |= out[6 * i] == cut;
        }
        assertTrue(split);
    }

    @Test
    void bandsHandleConcavePolygonsAsEvenOdd() {
        // U shape: two prongs above y=5 (screen, y down => prongs at top).
        float[] u = {0, 0, 2, 0, 2, 5, 4, 5, 4, 0, 6, 0, 6, 10, 0, 10};
        float[] out = new float[6 * 64];
        int q = MagShape.bands(u, 8, Float.NEGATIVE_INFINITY, new float[9], new float[24], out);
        assertEquals(shoelace(u, 8), trapArea(out, q, -1, 11), 1e-4);
    }

    @Test
    void dilateGrowsEveryEdgeOutwardInEitherWinding() {
        float[] sq = {0, 0, 10, 0, 10, 10, 0, 10};
        float[] rev = {0, 10, 10, 10, 10, 0, 0, 0};
        float[] out = new float[8];
        for (float[] p : new float[][]{sq, rev}) {
            MagShape.dilate(p, 4, 1, out);
            assertEquals(144, shoelace(out, 4), 1e-3);
        }
    }

    @Test
    void magazineShowsOnlyWhenSeatedOrCarriedByAReload() {
        assertTrue(GunAnimator.showsMag(true, null));
        assertFalse(GunAnimator.showsMag(false, null));
        assertTrue(GunAnimator.showsMag(false, GunAction.RELOAD_EMPTY));
        for (GunAction a : new GunAction[]{GunAction.INSPECT, GunAction.INSPECT_EMPTY, GunAction.FIRE,
                GunAction.CYCLE, GunAction.MODE_SWITCH, GunAction.DRAW}) {
            assertFalse(GunAnimator.showsMag(false, a), a + " with no magazine");
        }
    }

    @Test
    void handAngleLandsOnTheWorldScreenPosition() {
        for (float[] c : new float[][]{{70, 55, 4}, {70 / 4F, 55, 4}, {70, 70, 3}, {30, 80, -2.5F}}) {
            float h = ViewmodelMath.handAngle(c[2], c[0], c[1]);
            double world = Math.tan(Math.toRadians(c[2])) / Math.tan(Math.toRadians(c[0] / 2));
            double hand = Math.tan(Math.toRadians(h)) / Math.tan(Math.toRadians(c[1] / 2));
            assertEquals(world, hand, 1e-5, "fov " + c[0] + " / " + c[1]);
        }
        // 1080p, world 70, hand 55: 4 deg -> 54 px from centre, not 72.
        float h = ViewmodelMath.handAngle(4, 70, 55);
        assertEquals(54, 540 * Math.tan(Math.toRadians(h)) / Math.tan(Math.toRadians(27.5)), 0.5);
    }
}
