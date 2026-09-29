package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Crosshair = vanishing point of the barrel direction through the level projection (GameRenderer.renderLevel). */
class CrosshairProjectionTest {
    static final int W = 1920, H = 1080;

    /** {@code getProjectionMatrix x bobHurt x bobView}, as {@code renderLevel} composes it. */
    static Matrix4f level(float hurtDeg, float hurtDir, float walk, float bob) {
        Matrix4f m = new Matrix4f().perspective((float) Math.toRadians(70), (float) W / H, 0.05F, 512);
        m.rotateY((float) Math.toRadians(-hurtDir)).rotateZ((float) Math.toRadians(-hurtDeg))
                .rotateY((float) Math.toRadians(hurtDir));
        float f1 = -walk;
        m.translate((float) Math.sin(f1 * Math.PI) * bob * 0.5F, -Math.abs((float) Math.cos(f1 * Math.PI) * bob), 0)
                .rotateZ((float) Math.toRadians(Math.sin(f1 * Math.PI) * bob * 3))
                .rotateX((float) Math.toRadians(Math.abs(Math.cos(f1 * Math.PI - 0.2F) * bob) * 5));
        return m;
    }

    static float[] px(Matrix4f proj, Vector3f p) {
        Vector4f v = proj.transform(new Vector4f(p, 1));
        return new float[]{(v.x / v.w + 1) / 2 * W, (1 - v.y / v.w) / 2 * H};
    }

    /**
     * Round from a muzzle beside the eye along the barrel: far along its path it lands on the crosshair under hurt
     * tilt + bob; unbobbed projection misses by the tilt.
     */
    @Test
    void roundPathConvergesOnTheCrosshairUnderHurtAndBob() {
        Vector3f dir = new Vector3f(0.03F, -0.02F, -1).normalize();
        Vector3f muzzle = new Vector3f(0.07F, -0.05F, -0.6F);
        for (float[] c : new float[][]{{0, 0, 0, 0}, {14, 60, 0.3F, 0.1F}, {-9, -120, 1.7F, 0.07F}}) {
            Matrix4f proj = level(c[0], c[1], c[2], c[3]);
            float[] cross = new float[2];
            assertTrue(ViewmodelMath.vanish(proj, dir, W, H, cross));
            float[] far = px(proj, new Vector3f(dir).mul(1e5F).add(muzzle));
            assertEquals(cross[0], far[0], 0.05F, "x " + c[0]);
            assertEquals(cross[1], far[1], 0.05F, "y " + c[0]);
            if (c[0] != 0) {
                float[] plain = new float[2];
                ViewmodelMath.vanish(level(0, 0, 0, 0), dir, W, H, plain);
                assertTrue(Math.hypot(plain[0] - far[0], plain[1] - far[1]) > 10, "camera tilt moves it");
            }
        }
        assertTrue(!ViewmodelMath.vanish(level(0, 0, 0, 0), new Vector3f(0, 0, 1), W, H, new float[2]), "behind");
    }
}
