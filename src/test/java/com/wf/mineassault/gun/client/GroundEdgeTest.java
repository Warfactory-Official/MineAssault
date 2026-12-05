package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.WalkSway;
import org.junit.jupiter.api.Test;

import static com.wf.mineassault.gun.client.GroundEdge.Edge.LAND;
import static com.wf.mineassault.gun.client.GroundEdge.Edge.NONE;
import static com.wf.mineassault.gun.client.GroundEdge.Edge.TAKEOFF;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GroundEdgeTest {
    @Test
    void groundedStaysQuietAndAgeSaturates() {
        GroundEdge g = new GroundEdge();
        assertEquals(NONE, g.tick(true, 0));
        assertEquals(WalkSway.LAND_TICKS, g.age());
    }

    @Test
    void risingLeaveIsTakeoffFallingLeaveIsNot() {
        GroundEdge up = new GroundEdge();
        assertEquals(TAKEOFF, up.tick(false, 0.4));
        assertEquals(0, up.age());
        assertFalse(up.onGround());
        assertEquals(NONE, new GroundEdge().tick(false, -0.1));
    }

    @Test
    void landingReportsPeakFallSpeedThenResets() {
        GroundEdge g = new GroundEdge();
        g.tick(false, 0.4);
        g.tick(false, -0.3);
        g.tick(false, -0.7);
        g.tick(false, -0.5);
        assertEquals(LAND, g.tick(true, 0));
        assertEquals(0.7F, g.landSpeed());
        assertEquals(NONE, g.tick(true, 0));
        assertEquals(1, g.age());
        g.tick(false, -0.1);
        assertEquals(LAND, g.tick(true, 0));
        assertEquals(0.1F, g.landSpeed());
    }
}
