package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.AttachmentDef;
import org.joml.Vector3fc;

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

    /** PiP needs a lens to draw on; a {@code pip} sight without one is an ordinary zoomed sight. */
    public static boolean pip(AttachmentDef.Sight s) {
        return s.pip() && s.lensNode() != null;
    }

    /** World FOV divisor at full ADS: PiP => gun {@code ads.zoom} (magnification in the picture), else {@code zoom[0]}. */
    public static float worldZoom(float gunZoom, AttachmentDef.Sight s) {
        return pip(s) ? gunZoom : s.zoom().getFirst();
    }

    /** Mouse-turn divisor: {@code shown} = scope picture drawn => magnification eased by ADS, never below world zoom. */
    public static float turnZoom(float worldZoom, float magnification, float adsEased, boolean shown) {
        return shown ? Math.max(worldZoom, 1 + (magnification - 1) * adsEased) : worldZoom;
    }

    /**
     * Vertical FOV of the (square) scope picture filling the lens disc.
     *
     * @param lensTan tan of the lens angular radius under the hand projection
     * @param baseFovDeg configured (naked-eye) world FOV: magnification is relative to it
     */
    /**
     * Narrowest picture FOV vanilla's culling survives: {@code Frustum.offsetToFullyIncludeCameraCube} backs the camera
     * off 4 blocks a step until its 8-block cell fits, with no bound => past the far plane it never ends.
     */
    public static float minFovDeg(float far) {
        return (float) Math.toDegrees(2 * Math.atan(CELL_REACH / (far - CELL_REACH)));
    }

    /** Half diagonal of the camera cell (8 blocks) + one 4-block step, blocks. */
    static final float CELL_REACH = 4 * (float) Math.sqrt(3) + 4;

    public static float fovDeg(float lensTan, float handFovDeg, float baseFovDeg, float zoom) {
        double world = lensTan * Math.tan(Math.toRadians(baseFovDeg) / 2) / Math.tan(Math.toRadians(handFovDeg) / 2);
        return (float) Math.toDegrees(2 * Math.atan(world / zoom));
    }

    /**
     * Shadow hole, lens radii: {@code out = {x, y, radius}} on picture axes {@code x}, {@code y}; {@code radius <= 0}
     * => black. Eye off the axis toward +x => hole moves -x (dark crescent on the eye's side).
     *
     * @param p exit pupil; {@code a} unit optical axis away from the eye; {@code x}, {@code y} unit picture axes;
     *          {@code r} lens radius; {@code relief} exit pupil to lens
     */
    public static void shadow(Vector3fc p, Vector3fc a, Vector3fc x, Vector3fc y, float r, float relief, float[] out) {
        float along = -p.dot(a);
        float lx = -p.x() - along * a.x();
        float ly = -p.y() - along * a.y();
        float lz = -p.z() - along * a.z();
        float box = EYE_BOX * r;
        out[0] = -(lx * x.x() + ly * x.y() + lz * x.z()) / box;
        out[1] = -(lx * y.x() + ly * y.y() + lz * y.z()) / box;
        out[2] = OPEN * Math.max(0, 1 - RELIEF_LOSS * Math.abs(along) / relief);
    }

    /** Level {@code i} of {@code n} stepped by {@code dir}, wrapping. */
    public static int step(int i, int n, int dir) {
        return Math.floorMod(i + dir, n);
    }
}
