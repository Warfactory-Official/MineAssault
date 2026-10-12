package com.wf.mineassault.anim;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HingeTest {
    static final float E = 1e-5F;

    /** 90 deg about z through (2, 1, 0): endpoints exact, every step on the circle about the pivot. */
    @Test
    void pivotRotationFollowsTheArc() {
        Matrix4f full = new Matrix4f().translation(2, 1, 0).rotateZ((float) Math.toRadians(90)).translate(-2, -1, 0);
        assertTrue(Hinge.partial(full, 0, new Matrix4f()).equals(new Matrix4f(), E));
        assertTrue(Hinge.partial(full, 1, new Matrix4f()).equals(full, E));
        Vector3f p = new Vector3f(5, 1, 3);
        for (float t = 0.1F; t < 1; t += 0.1F) {
            Vector3f q = Hinge.partial(full, t, new Matrix4f()).transformPosition(new Vector3f(p));
            assertEquals(3, q.distance(2, 1, 3), E, "radius at " + t);
            assertEquals(Math.toRadians(90 * t), Math.atan2(q.y - 1, q.x - 2), 1e-4, "angle at " + t);
        }
    }

    /** Screw: along-axis translation linear, rotation proportional, scale lerped; 1 => exact. */
    @Test
    void screwAndScaleInterpolate() {
        Matrix4f full = new Matrix4f().translation(1, 2, 4).rotateZ(1.2F).scale(2);
        Matrix4f half = Hinge.partial(full, 0.5F, new Matrix4f());
        assertEquals(2, half.transformPosition(new Vector3f()).z, E, "half the axial move");
        assertEquals(1.5F, half.getScale(new Vector3f()).x, E);
        assertTrue(Hinge.partial(full, 1, new Matrix4f()).equals(full, E));
        Matrix4f slide = new Matrix4f().translation(3, 0, 0);
        assertTrue(Hinge.partial(slide, 0.25F, new Matrix4f()).equals(new Matrix4f().translation(0.75F, 0, 0), E));
    }
}
