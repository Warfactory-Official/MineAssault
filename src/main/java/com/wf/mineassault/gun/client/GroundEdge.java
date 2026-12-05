package com.wf.mineassault.gun.client;

import com.wf.mineassault.aim.WalkSway;

/** Ground-contact edges of the local player: landing / takeoff events, ticks since the last edge, peak fall speed. */
final class GroundEdge {
    enum Edge {NONE, LAND, TAKEOFF}

    private boolean onGround = true;
    private int age = WalkSway.LAND_TICKS;
    private float fallSpeed;
    private float landSpeed;

    boolean onGround() {
        return onGround;
    }

    /** Ticks since the last edge, capped at {@link WalkSway#LAND_TICKS}. */
    int age() {
        return age;
    }

    /** {@link Edge#LAND} => {@code landSpeed / FULL_FALL} is the impact strength. */
    float landSpeed() {
        return landSpeed;
    }

    /** {@code dy}: vertical delta movement; TAKEOFF only when rising. */
    Edge tick(boolean ground, double dy) {
        Edge edge = Edge.NONE;
        if (ground != onGround) {
            age = 0;
            if (ground) {
                landSpeed = fallSpeed;
                edge = Edge.LAND;
            } else if (dy > 0) {
                edge = Edge.TAKEOFF;
            }
            onGround = ground;
        } else {
            age = Math.min(age + 1, WalkSway.LAND_TICKS);
        }
        fallSpeed = ground ? 0 : (float) Math.max(fallSpeed, -dy);
        return edge;
    }
}
