package com.wf.mineassault.guided;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LockTrackTest {
    static final int LOCK = 40;
    static final int GRACE = 10;
    static final int A = 7;
    static final int B = 9;

    /** Target held valid {@code n} ticks. */
    static void hold(LockTrack t, int n) {
        for (int i = 0; i < n; i++) {
            t.tick(true, LockTrack.NONE, LOCK, GRACE);
        }
    }

    static void lose(LockTrack t, int n, int best) {
        for (int i = 0; i < n; i++) {
            t.tick(false, t.searching(false, GRACE) ? best : LockTrack.NONE, LOCK, GRACE);
        }
    }

    @Test
    void locksOnTheLockTimeTickNotBefore() {
        LockTrack t = new LockTrack();
        t.tick(false, A, LOCK, GRACE);
        assertEquals(A, t.target());
        assertEquals(1, t.progress());
        hold(t, LOCK - 2);
        assertFalse(t.locked(LOCK), "tick " + (LOCK - 1));
        hold(t, 1);
        assertTrue(t.locked(LOCK));
        hold(t, 100);
        assertEquals(LOCK, t.progress(), "clamped");
    }

    @Test
    void graceFreezesProgressThenResets() {
        LockTrack t = new LockTrack();
        t.tick(false, A, LOCK, GRACE);
        hold(t, 19);
        lose(t, GRACE, B);
        assertEquals(A, t.target(), "within grace: held, no switch");
        assertEquals(20, t.progress(), "frozen");
        hold(t, 1);
        assertEquals(21, t.progress(), "resumed");
        lose(t, GRACE + 1, LockTrack.NONE);
        assertEquals(LockTrack.NONE, t.target());
        assertEquals(0, t.progress());
    }

    @Test
    void graceEndAcquiresTheNextCandidateAtOnce() {
        LockTrack t = new LockTrack();
        t.tick(false, A, LOCK, GRACE);
        hold(t, LOCK);
        assertTrue(t.locked(LOCK));
        lose(t, GRACE, B);
        assertTrue(t.locked(LOCK), "locked through grace");
        lose(t, 1, B);
        assertEquals(B, t.target());
        assertEquals(1, t.progress());
        assertFalse(t.locked(LOCK));
    }

    @Test
    void searchingOnlyWithoutTargetOrAtGraceEnd() {
        LockTrack t = new LockTrack();
        assertTrue(t.searching(false, GRACE));
        t.tick(false, A, LOCK, GRACE);
        assertFalse(t.searching(true, GRACE));
        assertFalse(t.searching(false, GRACE));
        lose(t, GRACE, LockTrack.NONE);
        assertTrue(t.searching(false, GRACE));
    }

    @Test
    void resetDropsLock() {
        LockTrack t = new LockTrack();
        t.tick(false, A, LOCK, GRACE);
        hold(t, LOCK);
        t.reset();
        assertFalse(t.locked(LOCK));
        assertEquals(LockTrack.NONE, t.target());
    }

    @Test
    void gateIsConeAndRange() {
        Vec3 eye = new Vec3(0, 64, 0);
        Vec3 dir = new Vec3(0, 0, 1);
        double at4 = Math.tan(Math.toRadians(4));
        assertTrue(LockGeometry.inGate(eye, dir, eye.add(at4 * 99, 0, 99), 5, 100));
        assertFalse(LockGeometry.inGate(eye, dir, eye.add(Math.tan(Math.toRadians(6)) * 99, 0, 99), 5, 100), "cone");
        assertFalse(LockGeometry.inGate(eye, dir, eye.add(0, 0, 100.5), 5, 100), "range");
        assertFalse(LockGeometry.inGate(eye, dir, eye.add(0, 0, -10), 5, 100), "behind");
        assertEquals(4, LockGeometry.offAxisDeg(eye, dir, eye.add(0, at4 * 50, 50)), 1e-9);
    }

    @Test
    void coneBoxHoldsTheCone() {
        Vec3 eye = new Vec3(3, 70, -2);
        Vec3 dir = new Vec3(1, 0.4, -0.3).normalize();
        double cone = 20;
        double range = 60;
        AABB box = LockGeometry.coneBox(eye, dir, cone, range);
        Vec3 u = dir.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 v = dir.cross(u);
        for (int i = 0; i < 64; i++) {
            double a = i * Math.PI / 32;
            Vec3 off = u.scale(Math.cos(a)).add(v.scale(Math.sin(a)));
            double th = Math.toRadians(cone);
            for (double d : new double[]{1, range / 2, range}) {
                Vec3 p = eye.add(dir.scale(d * Math.cos(th))).add(off.scale(d * Math.sin(th)));
                assertTrue(box.inflate(1e-9).contains(p), p.toString());
            }
        }
    }
}
