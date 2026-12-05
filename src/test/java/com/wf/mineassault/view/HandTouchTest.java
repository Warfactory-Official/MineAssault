package com.wf.mineassault.view;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandTouchTest {
    static final Vector3f RIGHT = new Vector3f(1, 0, 0), LEFT = new Vector3f(0, 1, 0), MAG = new Vector3f(0, 0, 1),
            GRAB = new Vector3f(2, 2, 0), SIGHT = new Vector3f(5, 5, 5), BROW = new Vector3f(-1, -1, -1),
            FLIP = new Vector3f(7, 0, 7), MUZZLE = new Vector3f(0, 0, -4), BREECH = new Vector3f(0, 0, -1);

    final Map<RigRole, Vector3f> under = new EnumMap<>(RigRole.class);
    boolean mag, grab, pumpGrab, sight, launcher;
    boolean sawPump;
    final HandTouch t = new HandTouch();
    final HandTouch.In in = new HandTouch.In();
    final HandTouch.Points points = new HandTouch.Points() {
        @Override
        public boolean launcherHold() {
            return launcher;
        }

        @Override
        public boolean underGrip(RigRole role, Vector3f out) {
            Vector3f v = under.get(role);
            if (v != null) out.set(v);
            return v != null;
        }

        @Override
        public boolean magHold(Vector3f out) {
            if (mag) out.set(MAG);
            return mag;
        }

        @Override
        public boolean launcherPath(Vector3fc trigger, @Nullable GunAction action, float fraction, Vector3f out) {
            Vector3fc[] pts = new Vector3fc[LauncherHands.Point.values().length];
            pts[LauncherHands.Point.TRIGGER.ordinal()] = trigger;
            pts[LauncherHands.Point.GRAB.ordinal()] = GRAB;
            pts[LauncherHands.Point.POUCH.ordinal()] = new Vector3f(0, -3, 0);
            pts[LauncherHands.Point.BREECH.ordinal()] = BREECH;
            pts[LauncherHands.Point.MUZZLE.ordinal()] = MUZZLE;
            return LauncherHands.at(action, false, fraction, pts, out);
        }

        @Override
        public boolean underGrab(boolean pump, Vector3f out) {
            sawPump = pump;
            if (grab) out.set(GRAB);
            return grab;
        }

        @Override
        public boolean sight(Vector3f out) {
            if (sight) out.set(SIGHT);
            return sight;
        }

        @Override
        public void brow(Vector3f out) {
            out.set(BROW);
        }
    };

    HandTouchTest() {
        in.grab = FLIP;
        under.put(RigRole.GRIP_RIGHT, RIGHT);
        under.put(RigRole.GRIP_LEFT, LEFT);
    }

    void assertGoal(int side, Vector3fc at, float w) {
        assertEquals(w, t.weight[side], 1e-6F, "weight " + side);
        if (w > 0) assertEquals(0, t.at[side].distance(at), 1e-5F, "at " + side);
    }

    @Test
    void noUnderbarrelTouchesNothing() {
        under.clear();
        t.solve(in, points);
        assertGoal(0, RIGHT, 0);
        assertGoal(1, RIGHT, 0);
    }

    @Test
    void underbarrelGripsByHold() {
        in.hold = 0.6F;
        t.solve(in, points);
        assertGoal(0, RIGHT, 0.6F);
        assertGoal(1, LEFT, 0.6F);
    }

    @Test
    void launcherLeftHoldsTheMagazineRightFollowsThePathByReach() {
        in.hold = 1;
        launcher = true;
        mag = true;
        in.action = GunAction.UNLOAD;
        in.stepFraction = 0.35F;
        in.reach = 0.5F;
        t.solve(in, points);
        assertGoal(1, MAG, 1);
        Vector3f path = new Vector3f();
        assertTrue(points.launcherPath(RIGHT, in.action, in.stepFraction, path));
        assertGoal(0, new Vector3f(RIGHT).lerp(path, 0.5F), 1);
        in.reach = 0;
        t.solve(in, points);
        assertGoal(0, RIGHT, 1);
    }

    @Test
    void launcherNeverTakesTheUnderGrab() {
        in.hold = 1;
        launcher = true;
        mag = true;
        grab = true;
        in.reach = 1;
        t.solve(in, points);
        assertGoal(1, MAG, 1);
    }

    @Test
    void priorityNvgThenFlipThenGrabThenSightThenHold() {
        in.hold = 0.5F;
        in.reach = 1;
        in.nvg = 0.3F;
        in.flip = 0.4F;
        in.sightWeight = 0.7F;
        in.grabValid = true;
        grab = true;
        sight = true;
        t.solve(in, points);
        assertGoal(1, BROW, 0.3F);
        in.nvg = 0;
        t.solve(in, points);
        assertGoal(1, FLIP, 0.4F);
        in.grabValid = false;
        t.solve(in, points);
        assertEquals(0, t.weight[1]);
        in.flip = 0;
        t.solve(in, points);
        assertGoal(1, new Vector3f(LEFT).lerp(GRAB, 1), 0.5F + 0.5F * 1);
        in.underClipped = true;
        t.solve(in, points);
        assertGoal(1, SIGHT, 0.7F);
        in.sightWeight = 0;
        t.solve(in, points);
        assertGoal(1, LEFT, 0.5F);
    }

    @Test
    void grabBlendsFromTheHeldGripByReachAndPumpsOnCycle() {
        in.hold = 0.5F;
        in.reach = 0.25F;
        grab = true;
        in.action = GunAction.CYCLE;
        t.solve(in, points);
        assertTrue(sawPump);
        assertGoal(1, new Vector3f(LEFT).lerp(GRAB, 0.25F), 0.5F + 0.5F * 0.25F);
        in.hold = 0;
        t.solve(in, points);
        assertFalse(sawPump && in.action != GunAction.CYCLE);
        assertGoal(1, GRAB, 0.25F);
    }

    @Test
    void absentGrabAndSightHoldNothing() {
        in.reach = 1;
        in.sightWeight = 1;
        t.solve(in, points);
        assertEquals(0, t.weight[1]);
    }
}
