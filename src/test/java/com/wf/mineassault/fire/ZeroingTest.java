package com.wf.mineassault.fire;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.function.DoubleUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZeroingTest {
    /** 5.56-like: 45 blocks/tick, quadratic drag, 9.8 / 400 gravity. */
    static final double SPEED = 45;
    static final float G = 9.8F / 400;
    static final DoubleUnaryOperator DECAY = v -> Math.max(0.99 - 1.0e-4 * v, 0);

    /** Independent march of the same recurrence; point where it passes {@code x . aim = range}. */
    static Vec3 march(Vec3 from, Vec3 v, Vec3 aim, double range) {
        Vec3 p = from;
        for (int i = 0; i < 10_000; i++) {
            Vec3 n = p.add(v);
            if (n.dot(aim) >= range) {
                double f = (range - p.dot(aim)) / (n.dot(aim) - p.dot(aim));
                return p.add(v.scale(f));
            }
            p = n;
            double k = DECAY.applyAsDouble(v.length());
            v = new Vec3(v.x * k, v.y * k - G, v.z * k);
        }
        throw new AssertionError("never reached " + range);
    }

    @Test
    void sightLineMeetsPathAtZero() {
        for (double pitch : new double[]{-20, 0, 10}) {
            Vec3 aim = Vec3.directionFromRotation((float) pitch, 30).normalize();
            for (double range : new double[]{100, 300, 800}) {
                Zeroing.Solution z = Zeroing.solve(aim, 0.02, -0.065, range, SPEED, DECAY, G);
                Vec3 hit = march(z.origin(), z.dir().scale(SPEED), aim, range);
                assertTrue(hit.distanceTo(aim.scale(range)) < 1e-4, pitch + " / " + range + ": " + hit.distanceTo(aim.scale(range)));
                assertEquals(1, z.dir().length(), 1e-12);
                Vector3d turned = z.transform().transformDirection(new Vector3d(aim.x, aim.y, aim.z));
                assertEquals(z.dir().x, turned.x, 1e-12);
                assertEquals(z.dir().y, turned.y, 1e-12);
                assertEquals(z.dir().z, turned.z, 1e-12);
            }
        }
    }

    /**
     * Drawn muzzle as launched (13 cm over the eye, 75 cm ahead): path meets the sight line at the zero; solved from the
     * pack height instead (65 mm under) and launched there => 19.5 cm off at 100 m (the harness burst artefact aside).
     */
    @Test
    void zeroFromTheLaunchOrigin() {
        Vec3 aim = Vec3.directionFromRotation(-5F, 30).normalize();
        Vec3 right = aim.cross(new Vec3(0, 1, 0)).normalize(), up = right.cross(aim);
        Vec3 o = up.scale(0.13).add(right.scale(0.03)).add(aim.scale(0.75));
        for (double range : new double[]{100, 300}) {
            Zeroing.Solution z = Zeroing.solve(aim, o, range, SPEED, DECAY, G);
            assertTrue(march(o, z.dir().scale(SPEED), aim, range).distanceTo(aim.scale(range)) < 1e-4, "range " + range);
            assertEquals(o, z.origin());
        }
        Zeroing.Solution pack = Zeroing.solve(aim, 0, -0.065, 100, SPEED, DECAY, G);
        double miss = march(o, pack.dir().scale(SPEED), aim, 100).distanceTo(aim.scale(100));
        assertTrue(miss > 0.19 && miss < 0.2, "pack height from the drawn muzzle: " + miss);
    }

    /** Bore offset in the sight frame: right = aim x up, up = right x aim. */
    @Test
    void boreOffsetFrame() {
        Zeroing.Solution z = Zeroing.solve(new Vec3(0, 0, 1), 0.03, -0.06, 100, SPEED, DECAY, G);
        assertEquals(-0.03, z.origin().x, 1e-12, "facing +z: right = -x");
        assertEquals(-0.06, z.origin().y, 1e-12);
        assertEquals(0, z.origin().z, 1e-12);
    }

    /** Beyond reach => sight line itself. */
    @Test
    void unreachableKeepsAim() {
        Vec3 aim = new Vec3(0, 0, 1);
        Zeroing.Solution z = Zeroing.solve(aim, 0, -0.06, 800, 0.5, v -> 0.5, G);
        assertEquals(aim, z.dir());
        assertEquals(0, z.angular().radians(), 1e-12);
    }

    @Test
    void sightFlexChangesTheZeroTargetAndAngularMatrix() {
        Vec3 sight = new Vec3(0, 0, 1);
        Vec3 origin = new Vec3(0.02, -0.06, 0.7);
        Vec3 shifted = SightDynamics.ray(sight, 0.2F, -0.1F);
        Zeroing.Solution z = Zeroing.solveWithSightError(sight, origin, 100, SPEED, DECAY, G, 0.2F, -0.1F);
        Vec3 hit = march(origin, z.dir().scale(SPEED), shifted, 100);
        assertTrue(hit.distanceTo(shifted.scale(100)) < 1e-4);
        Vector3d turned = z.transform().transformDirection(new Vector3d(sight.x, sight.y, sight.z));
        assertEquals(z.dir().x, turned.x, 1e-12);
        assertEquals(z.dir().y, turned.y, 1e-12);
        assertEquals(z.dir().z, turned.z, 1e-12);
    }

    @Test
    void bench() {
        Vec3 aim = Vec3.directionFromRotation(-3, 0);
        double sink = 0;
        for (int i = 0; i < 20_000; i++) {
            sink += Zeroing.solve(aim, 0, -0.065, 800, SPEED, DECAY, G).dir().y;
        }
        long t0 = System.nanoTime();
        int n = 20_000;
        for (int i = 0; i < n; i++) {
            sink += Zeroing.solve(aim, 0, -0.065, 100 + i % 8 * 100, SPEED, DECAY, G).dir().y;
        }
        double us = (System.nanoTime() - t0) / 1e3 / n;
        System.out.printf("Zeroing.solve 100..800 m: %.2f us/shot (%s)%n", us, sink);
        assertTrue(us < 50, us + " us");
    }
}
