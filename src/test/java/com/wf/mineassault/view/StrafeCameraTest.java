package com.wf.mineassault.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrafeCameraTest {
    @Test
    void directionsFollowTheBodyYaw() {
        float[] w = new float[3];
        // yaw 0 faces +z, right = -x
        StrafeCamera.directions(0.2F, 0, 0, w);
        assertEquals(1F, w[0], 1e-4);
        assertEquals(0F, w[1], 1e-4);
        StrafeCamera.directions(-0.2F, 0, 0, w);
        assertEquals(1F, w[1], 1e-4);
        StrafeCamera.directions(0, -0.2F, 0, w);
        assertEquals(1F, w[2], 1e-4);
        StrafeCamera.directions(0, 0.2F, 0, w);
        assertEquals(0F, w[0] + w[1] + w[2], 1e-4);
        // yaw 90 faces -x, left = +z
        StrafeCamera.directions(0, 0.2F, 90, w);
        assertEquals(1F, w[0], 1e-4);
    }

    @Test
    void curveIsPeriodic() {
        float[] k = {0, 1, 0, -1};
        assertEquals(StrafeCamera.at(k, 0.3F), StrafeCamera.at(k, 1.3F), 1e-5);
        assertTrue(Math.abs(StrafeCamera.at(k, 0.25F) - 1F) < 1e-4);
    }
}
