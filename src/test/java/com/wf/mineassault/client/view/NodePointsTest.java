package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodePointsTest {
    @Test
    void projectsVisibleNodesThroughTheHandCamera() {
        Matrix4f clip = new Matrix4f().setPerspective((float) Math.toRadians(70), 16F / 9, 0.001F, 4);
        Vector3f px = new Vector3f();
        assertTrue(NodePoints.project(clip, new Vector3f(0, 0, -1), 1600, 900, px));
        assertEquals(800, px.x, 1e-4F);
        assertEquals(450, px.y, 1e-4F);
        assertTrue(NodePoints.project(clip, new Vector3f(0.1F, 0, -1), 1600, 900, px));
        assertTrue(px.x > 800);
        assertFalse(NodePoints.project(clip, new Vector3f(0, 0, 1), 1600, 900, px));
    }
}
