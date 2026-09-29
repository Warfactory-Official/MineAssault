package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArmIkTest {
    /** Chain along +x from (0, 0, 0): upper 3, lower 4 (joint frames rotated so the bone is not a frame axis). */
    static Matrix4f[] chain() {
        Matrix4f upper = new Matrix4f().rotateXYZ(0.3F, -0.5F, 0.2F);
        Vector3f el = upper.transformDirection(new Vector3f(3, 0, 0));
        Matrix4f lower = new Matrix4f().translation(el).rotateXYZ(-0.2F, 0.1F, 0.7F);
        Vector3f hand = lower.transformPosition(new Vector3f(0, 4, 0));
        return new Matrix4f[]{upper, lower, new Matrix4f().translation(hand)};
    }

    static void check(Vector3f shoulder, float wantUpper) {
        Matrix4f[] c = chain();
        Vector3f elbowLocal = new Matrix4f(c[0]).invert().transformPosition(c[1].getTranslation(new Vector3f()));
        Vector3f hand = c[2].getTranslation(new Vector3f());
        Vector3f handLocal = new Matrix4f(c[1]).invert().transformPosition(new Vector3f(hand));
        new ArmIk().solve(c[0], c[1], hand, shoulder, new Vector3f(0, -1, 0));
        assertTrue(c[0].getTranslation(new Vector3f()).distance(shoulder) < 1e-5F, "upper at the shoulder");
        Vector3f elbow = c[1].getTranslation(new Vector3f());
        assertTrue(c[0].transformPosition(new Vector3f(elbowLocal)).distance(elbow) < 1e-4F, "upper bone ends at the elbow");
        assertTrue(c[1].transformPosition(new Vector3f(handLocal)).distance(hand) < 1e-4F, "lower bone ends at the hand");
        assertEquals(wantUpper, elbow.distance(shoulder), 1e-4F, "upper length");
        assertEquals(4, hand.distance(elbow), 1e-4F, "lower kept");
        Vector3f mid = new Vector3f(shoulder).add(hand).mul(0.5F);
        assertTrue(elbow.y < mid.y, "elbow toward the pole");
    }

    @Test
    void reachableKeepsLengths() {
        Vector3f hand = chain()[2].getTranslation(new Vector3f());
        check(new Vector3f(hand).add(-5, 1, 0.5F), 3);
    }

    @Test
    void outOfReachStretchesTheUpperArm() {
        Vector3f hand = chain()[2].getTranslation(new Vector3f());
        Vector3f s = new Vector3f(hand).add(-9, 2, 1);
        check(s, ArmIk.BEND * s.distance(hand) - 4);
    }
}
