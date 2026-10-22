package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LeafAngleTest {
    /** Notch turned by the solved angle lies on the line (perpendicular distance in the leaf's plane). */
    private static float miss(Matrix4f leaf, Vector3f a0, Matrix4f frame, float angle) {
        Matrix4f turned = new Matrix4f(leaf).rotateX(angle).mul(new Matrix4f(leaf).invert());
        Vector3f n = turned.transformPosition(new Vector3f(a0));
        Vector3f o = frame.getTranslation(new Vector3f());
        Vector3f d = frame.transformDirection(new Vector3f(0, 0, -1)).normalize();
        Vector3f w = n.sub(o);
        return w.fma(-w.dot(d), d).length();
    }

    @Test
    void notchLandsOnLineNearestRest() {
        Matrix4f leaf = new Matrix4f().translation(0, 0.9F, -0.8F);
        Vector3f a0 = new Vector3f(0, 0.95F, -0.25F);
        for (float lift : new float[] {-0.02F, 0, 0.01F, 0.05F, 0.12F}) {
            float pitch = 0.004F;
            Matrix4f frame = new Matrix4f().translation(0, 0.95F + lift, -0.25F).rotateX(pitch).translate(0, 0, 3);
            float angle = ViewmodelMath.leafAngle(leaf, a0, frame);
            assertEquals(0, miss(leaf, a0, frame, angle), 1e-5, "lift " + lift);
            if (lift != 0) {
                assertEquals(lift > 0, angle < 0, "notch behind the hinge rises on a -X turn: lift " + lift);
            }
            assertEquals(0, angle, 0.5, "root nearest the rest");
        }
    }

    @Test
    void rotatedScaledLeafFrame() {
        Matrix4f leaf = new Matrix4f().translation(0.1F, 0.3F, 0.2F).rotateY(0.7F).rotateZ(0.2F).scale(0.04F);
        Vector3f a0 = leaf.transformPosition(new Vector3f(0, 1.5F, 12));
        Vector3f up = leaf.transformDirection(new Vector3f(0, 1, 0)).normalize();
        Matrix4f frame = new Matrix4f(leaf).scale(25).setTranslation(new Vector3f(a0).fma(0.01F, up))
                .rotateX(0.003F).translate(0, 0, 4);
        float angle = ViewmodelMath.leafAngle(leaf, a0, frame);
        assertEquals(0, miss(leaf, a0, frame, angle), 1e-5);
    }
}
