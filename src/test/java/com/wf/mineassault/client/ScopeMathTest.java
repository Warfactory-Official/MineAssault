package com.wf.mineassault.client;

import com.wf.mineassault.client.view.ScopeMath;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScopeMathTest {
    private static double tanHalf(float fovDeg) {
        return Math.tan(Math.toRadians(fovDeg) / 2);
    }

    @Test
    void scopePictureMagnifiesTheLensAngleByZoom() {
        float lensTan = 0.2F;
        assertEquals(lensTan, tanHalf(ScopeMath.fovDeg(lensTan, 70, 70, 1)), 1e-6, "1x = what the lens covers");
        assertEquals(lensTan / 4.5, tanHalf(ScopeMath.fovDeg(lensTan, 70, 70, 4.5F)), 1e-6);
        // Hand projection narrower than the world's: the lens covers more world than its hand angle.
        double world = lensTan * Math.tan(Math.toRadians(70) / 2) / Math.tan(Math.toRadians(55) / 2);
        assertEquals(world / 10, tanHalf(ScopeMath.fovDeg(lensTan, 55, 70, 10)), 1e-6);
    }

    @Test
    void shadowOpensOnAxisAtReliefAndClosesAway() {
        float[] out = new float[3];
        float r = 0.02F;
        ScopeMath.shadow(0, 0, -0.1F, r, 0, 0, -1, 0.1F, out);
        assertEquals(0, out[0], 1e-6);
        assertEquals(0, out[1], 1e-6);
        assertEquals(0.94F, out[2], 1e-6, "full picture, thin tube ring");
        ScopeMath.shadow(0, 0, -0.12F, r, 0, 0, -1, 0.1F, out);
        assertEquals(0.94F * (1 - 1.5F * 0.2F), out[2], 1e-5, "eye 20% too far back");
        ScopeMath.shadow(0, 0, -0.2F, r, 0, 0, -1, 0.1F, out);
        assertEquals(0, out[2], 1e-6, "twice the relief: black");
    }

    @Test
    void lateralEyeOffsetMovesTheHoleAway() {
        float[] out = new float[3];
        float r = 0.02F;
        // Lens 0.35 r to the right of the eye => eye 0.35 r left of the axis => hole at the right rim.
        ScopeMath.shadow(0.35F * r, 0, -0.1F, r, 0, 0, -1, 0.1F, out);
        assertEquals(1, out[0], 1e-5);
        assertEquals(0, out[1], 1e-6);
        // Axis tilted up (gun kicked): exit pupil drops below the eye => eye above the axis => hole moves down.
        float a = 0.01F;
        ScopeMath.shadow(0, (float) Math.sin(a) * 0.1F, -(float) Math.cos(a) * 0.1F, r, 0, (float) Math.sin(a),
                -(float) Math.cos(a), 0.1F, out);
        assertEquals(0, out[1], 1e-5, "lens moved with its axis: still aligned");
        ScopeMath.shadow(0, 0, -0.1F, r, 0, (float) Math.sin(a), -(float) Math.cos(a), 0.1F, out);
        assertEquals(-0.1F * Math.sin(a) / (0.35F * r), out[1], 1e-3);
    }

    @Test
    void zoomLevelsWrap() {
        assertEquals(1, ScopeMath.step(0, 2, 1));
        assertEquals(0, ScopeMath.step(1, 2, 1));
        assertEquals(1, ScopeMath.step(0, 2, -1));
        assertEquals(0, ScopeMath.step(0, 1, 1));
    }
}
