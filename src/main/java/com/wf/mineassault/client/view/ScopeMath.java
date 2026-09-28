package com.wf.mineassault.client.view;

/**
 * PiP scope geometry, view space (eye at origin). Lens disc = unit disc of the scope picture; shadow = circular hole
 * in black, lens radii.
 */
public final class ScopeMath {
    /** Hole radius at perfect eye position: thin ring at the tube edge. */
    static final float OPEN = 0.94F;
    /** Hole radius lost per unit of relative eye-relief error {@code |d - relief| / relief}. */
    static final float RELIEF_LOSS = 1.5F;
    /** Lateral eye-box radius, lens radii: eye this far off the axis at the exit pupil => hole centre at the rim. */
    static final float EYE_BOX = 0.35F;

    private ScopeMath() {
    }

    /**
     * Vertical FOV of the (square) scope picture filling the lens disc.
     *
     * @param lensTan tan of the lens angular radius under the hand projection
     * @param baseFovDeg configured (naked-eye) world FOV: magnification is relative to it
     */
    public static float fovDeg(float lensTan, float handFovDeg, float baseFovDeg, float zoom) {
        double world = lensTan * Math.tan(Math.toRadians(baseFovDeg) / 2) / Math.tan(Math.toRadians(handFovDeg) / 2);
        return (float) Math.toDegrees(2 * Math.atan(world / zoom));
    }

    /**
     * Shadow hole, lens radii: {@code out = {x, y, radius}}; {@code radius <= 0} => black. Eye off the axis toward +x
     * => hole moves -x (dark crescent on the eye's side).
     *
     * @param c lens centre; {@code r} lens radius; {@code a} unit axis away from the eye; {@code relief} eye to ocular
     *          distance of the full picture
     */
    public static void shadow(float cx, float cy, float cz, float r, float ax, float ay, float az, float relief,
                              float[] out) {
        float d = cx * ax + cy * ay + cz * az;
        // Eye (origin) relative to the exit pupil P = C - a * relief, lateral part only.
        float ex = ax * relief - cx;
        float ey = ay * relief - cy;
        float ez = az * relief - cz;
        float along = ex * ax + ey * ay + ez * az;
        float lx = ex - along * ax;
        float ly = ey - along * ay;
        float box = EYE_BOX * r;
        out[0] = -lx / box;
        out[1] = -ly / box;
        out[2] = OPEN * Math.max(0, 1 - RELIEF_LOSS * Math.abs(d - relief) / relief);
    }

    /** Level {@code i} of {@code n} stepped by {@code dir}, wrapping. */
    public static int step(int i, int n, int dir) {
        return Math.floorMod(i + dir, n);
    }
}
