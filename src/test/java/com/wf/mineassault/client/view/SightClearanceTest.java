package com.wf.mineassault.client.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SightClearanceTest {
    static final float TAN = (float) Math.tan(Math.toRadians(35));
    /** Rear aperture ring 3 cm ahead around the axis (open centre); receiver top 2 cm under the axis; front post. */
    static final float[] RING = {-0.006F, -0.006F, -0.03F, 0.006F, -0.006F, -0.03F, 0.006F, -0.004F, -0.031F};
    static final float[] RECEIVER = {-0.02F, -0.02F, 0.1F, 0.02F, -0.02F, 0.1F, 0, -0.02F, -0.5F};
    static final float[] POST = {-0.001F, -0.003F, -0.4F, 0.001F, -0.003F, -0.4F, 0, 0.001F, -0.4F};
    /** Housing wall across the line of sight 8 cm ahead (MW eye inside a rear sight). */
    static final float[] WALL = {-0.02F, -0.02F, -0.08F, 0.02F, -0.02F, -0.08F, 0, 0.03F, -0.08F};

    static SightClearance of(float[]... tris) {
        SightClearance c = new SightClearance();
        c.begin();
        for (float[] t : tris) {
            c.triangle(t);
        }
        return c;
    }

    @Test
    void clearanceIsTheNearestLineOfSightDepth() {
        float[] side = {0.03F, -0.01F, -0.01F, 0.03F, 0.01F, -0.01F, 0.03F, 0, -0.5F};
        SightClearance c = of(RING, RECEIVER, POST, side);
        assertEquals(0.03F, c.clearance(0), 1e-6F);
        assertEquals(2, c.tube, "receiver + side wall outside the tube");
        assertEquals(Float.POSITIVE_INFINITY, of(RECEIVER).clearance(0));
        assertEquals(0.4F, c.clearance(0.035F), 1e-6F, "ring cut away");
    }

    /** Receiver on the axis from 0.17 m behind the eye to 2 cm ahead: at the eye both ways => no push. */
    @Test
    void receiverThroughTheEyeCapsThePush() {
        float[] housing = {-0.005F, 0.008F, 0.17F, 0.005F, 0.008F, 0.17F, 0, 0.008F, -0.02F};
        SightClearance c = of(housing);
        assertEquals(0, c.clearance(0), 1e-6F);
        assertEquals(0, c.behind(), 1e-6F);
        assertEquals(0, WeaponPose.push(c.clearance(0), c.behind(), null, 0.8F, false), 1e-6F);
        float[] stock = {-0.005F, 0.008F, 0.3F, 0.005F, 0.008F, 0.3F, 0, 0.008F, 0.1F};
        assertEquals(0.1F, of(stock).behind(), 1e-6F, "stock 10 cm behind");
        assertEquals(Float.POSITIVE_INFINITY, of(RING).behind(), "nothing behind");
    }

    /** Centre ray: wall inside the pack near plane => blocker at its depth; beyond it (visible before) => none. */
    @Test
    void blockerOnTheCentreRay() {
        SightClearance c = of(WALL, RING, POST);
        assertEquals(0.08F, c.block(0.09F), 1e-6F);
        assertEquals(0, c.block(0.07F), "wall past the pack near plane");
        assertEquals(0, of(RING).block(0.09F), "aperture: open centre");
    }

    /** Visible part between the eye and the near plane => cut; pushed past it => kept; beside / behind => none. */
    @Test
    void cutsCountVisibleTrianglesInsideTheNearPlane() {
        float[] housing = {-0.004F, 0.001F, -0.003F, 0.004F, 0.001F, -0.003F, 0, 0.004F, -0.004F};
        SightClearance c = of(housing);
        assertEquals(1, c.cuts(0, 0.00625F, TAN * 16 / 9, TAN));
        assertEquals(0, c.cuts(0.07F, WeaponPose.HAND_NEAR, TAN * 16 / 9, TAN));
        float[] beside = {0.07F, -0.05F, -0.004F, 0.08F, -0.05F, -0.004F, 0.075F, -0.04F, -0.004F};
        assertEquals(0, of(beside).cuts(0, 0.00625F, TAN * 16 / 9, TAN), "stock beside the eye: off screen");
        float[] behind = {-0.01F, 0, 0.01F, 0.01F, 0, 0.01F, 0, 0.01F, 0.02F};
        assertEquals(0, of(behind).cuts(0, 0.00625F, TAN * 16 / 9, TAN), "behind the eye");
    }
}
