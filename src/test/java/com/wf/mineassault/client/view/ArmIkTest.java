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

    static Vector3f check(Vector3f shoulder, Vector3f requestedHand) {
        Matrix4f[] c = chain();
        Vector3f elbowLocal = new Matrix4f(c[0]).invert().transformPosition(c[1].getTranslation(new Vector3f()));
        Vector3f restHand = c[2].getTranslation(new Vector3f());
        Vector3f handLocal = new Matrix4f(c[1]).invert().transformPosition(new Vector3f(restHand));
        Vector3f hand = new ArmIk().solve(c[0], c[1], restHand, requestedHand, shoulder,
                new Vector3f(0, -1, 0));
        assertTrue(c[0].getTranslation(new Vector3f()).distance(shoulder) < 1e-5F, "upper at the shoulder");
        Vector3f elbow = c[1].getTranslation(new Vector3f());
        assertTrue(c[0].transformPosition(new Vector3f(elbowLocal)).distance(elbow) < 1e-4F, "upper bone ends at the elbow");
        assertTrue(c[1].transformPosition(new Vector3f(handLocal)).distance(hand) < 1e-4F, "lower bone ends at the hand");
        assertEquals(3, elbow.distance(shoulder), 1e-4F, "upper length is preserved");
        assertEquals(4, hand.distance(elbow), 1e-4F, "lower kept");
        Vector3f mid = new Vector3f(shoulder).add(hand).mul(0.5F);
        assertTrue(elbow.y < mid.y, "elbow toward the pole");
        return hand;
    }

    @Test
    void reachableKeepsLengths() {
        Vector3f hand = chain()[2].getTranslation(new Vector3f());
        Vector3f shoulder = new Vector3f(hand).add(-5, 1, 0.5F);
        assertEquals(hand.x, check(shoulder, hand).x, 1e-4F);
    }

    @Test
    void outOfReachClampsTheWristAndPreservesTheArmRatio() {
        Vector3f hand = chain()[2].getTranslation(new Vector3f());
        Vector3f shoulder = new Vector3f(hand).add(-9, 2, 1);
        Vector3f resolved = check(shoulder, hand);
        assertTrue(resolved.distance(hand) > 1, "unreachable animation target is projected to the arm's reach");
        assertEquals(7 * 0.97F, resolved.distance(shoulder), 1e-3F, "wrist stays inside maximum reach");
    }

    @Test
    void movingAnExplicitHandTargetKeepsAuthoredSegmentLengths() {
        Matrix4f upper = new Matrix4f();
        Matrix4f lower = new Matrix4f().translation(3, 0, 0);
        Vector3f restHand = new Vector3f(7, 0, 0);
        Vector3f targetHand = new Vector3f(5, 2, 0);

        new ArmIk().solve(upper, lower, restHand, targetHand, new Vector3f(), new Vector3f(0, -1, 0));

        Vector3f elbow = lower.getTranslation(new Vector3f());
        assertEquals(3, elbow.distance(upper.getTranslation(new Vector3f())), 1e-5F);
        assertEquals(4, targetHand.distance(elbow), 1e-5F);
        assertEquals(5, targetHand.x, 1e-5F);
        assertEquals(2, targetHand.y, 1e-5F);
    }

    @Test
    void secondBoneMuchShorterThanTheFirstStillSolves() {
        Matrix4f upper = new Matrix4f();
        Matrix4f lower = new Matrix4f().translation(1, 0, 0);
        Vector3f hand = new ArmIk().solve(upper, lower, new Vector3f(1.01F, 0, 0), new Vector3f(0.5F, 0.5F, 0),
                new Vector3f(), new Vector3f(0, -1, 0));
        assertTrue(Float.isFinite(hand.x) && Float.isFinite(hand.y) && Float.isFinite(hand.z));
    }

    /** Re-seeded from the rest chain every frame (as the adapter does): a smooth target path => smooth joints. */
    @Test
    void elbowAndForearmTwistAreContinuousAlongASmoothTargetPath() {
        Vector3f prevElbow = null;
        Vector3f prevSide = null;
        for (int i = 0; i <= 200; i++) {
            float t = i / 200F;
            Matrix4f[] c = chain();
            Vector3f rest = c[2].getTranslation(new Vector3f());
            Vector3f shoulder = new Vector3f(rest).add(-5, 1, 0.5F);
            Vector3f target = new Vector3f(rest).add(-1.5F * t, 1.2F * (float) Math.sin(3 * t), 0.8F * t);
            new ArmIk().solve(c[0], c[1], rest, target, shoulder, new Vector3f(0, -1, 0));
            Vector3f elbow = c[1].getTranslation(new Vector3f());
            Vector3f side = c[1].transformDirection(new Vector3f(1, 0, 0)).normalize();
            if (prevElbow != null) {
                assertTrue(elbow.distance(prevElbow) < 0.1F, "elbow jump at step " + i);
                assertTrue(side.angle(prevSide) < 0.1F, "forearm twist jump at step " + i);
            }
            prevElbow = elbow;
            prevSide = side;
        }
    }

    /** Twist turns the forearm about its own axis toward the grip's +Z: axis and elbow kept, weight scales, capped. */
    @Test
    void twistMeetsTheGripAboutTheForearm() {
        Matrix4f lower = new Matrix4f().translation(1, 2, 3);
        assertEquals((float) Math.PI / 2, new ArmIk().twist(lower, new Vector3f(1, 0.3F, 0), 1), 1e-5F);
        assertTrue(lower.getColumn(2, new Vector3f()).distance(1, 0, 0) < 1e-5F, "+Z on the grip");
        assertTrue(lower.getColumn(1, new Vector3f()).distance(0, 1, 0) < 1e-6F, "forearm axis kept");
        assertTrue(lower.getTranslation(new Vector3f()).distance(1, 2, 3) < 1e-6F, "elbow kept");
        assertEquals((float) Math.PI / 4, new ArmIk().twist(new Matrix4f(), new Vector3f(1, 0, 0), 0.5F), 1e-5F);
        assertEquals(ArmIk.MAX_TWIST, new ArmIk().twist(new Matrix4f(), new Vector3f(0.01F, 0, -1), 1), 1e-5F);
    }
}
