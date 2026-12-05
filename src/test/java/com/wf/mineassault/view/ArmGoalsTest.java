package com.wf.mineassault.view;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArmGoalsTest {
    final ArmGoals g = new ArmGoals();

    @Test
    void blendLerpsGoalsAndSwitchesOrientationPastHalf() {
        g.blend(0, 0.25F, new Vector3f(4, 0, 0), new Vector3f(0, 4, 0), new Vector3f(0, 0, 4), new Quaternionf(), true);
        assertEquals(1, g.wrist[0].x, 1e-6F);
        assertEquals(1, g.shoulder[0].y, 1e-6F);
        assertEquals(1, g.pole[0].z, 1e-6F);
        assertFalse(g.oriented[0]);
        assertFalse(g.hinted[0]);
        g.blend(0, 0.75F, new Vector3f(), new Vector3f(), new Vector3f(), new Quaternionf().rotateY(1), true);
        assertTrue(g.oriented[0]);
        assertTrue(g.hinted[0]);
        assertEquals(1, g.hand[0].angle(), 1e-5F);
        g.blend(0, 0.5F, new Vector3f(), new Vector3f(), new Vector3f(), new Quaternionf(), false);
        assertEquals(0.5F, g.hand[0].angle(), 1e-5F);
        assertTrue(g.hinted[0]);
    }

    @Test
    void carryStoresInBodySpaceThenFollowsTheBody() {
        g.wrist[1].set(1, 2, 3);
        g.pole[1].set(0, 1, 0);
        g.oriented[1] = true;
        Matrix4f frame = new Matrix4f().translation(1, 0, 0).rotateY((float) Math.PI / 2);
        assertFalse(g.carry(1, 0, frame));
        g.wrist[1].set(9, 9, 9);
        g.pole[1].set(9, 9, 9);
        Matrix4f moved = new Matrix4f().translation(0, 5, 0).rotateY((float) Math.PI);
        assertTrue(g.carry(1, 1, moved));
        Matrix4f rel = new Matrix4f(moved).mul(new Matrix4f(frame).invertAffine());
        Vector3f want = rel.transformPosition(new Vector3f(1, 2, 3));
        assertEquals(0, g.wrist[1].distance(want), 1e-5F);
        assertEquals(1, g.pole[1].y, 1e-5F);
        assertTrue(g.oriented[1]);
    }

    @Test
    void carryWithoutAStoredGoalLeavesItAndForgetDropsIt() {
        g.wrist[0].set(3, 3, 3);
        assertTrue(g.carry(0, 1, new Matrix4f()));
        assertEquals(3, g.wrist[0].x);
        g.carry(0, 0, new Matrix4f());
        g.forgetHeld();
        g.wrist[0].set(8, 8, 8);
        assertTrue(g.carry(0, 1, new Matrix4f()));
        assertEquals(8, g.wrist[0].x);
    }
}
