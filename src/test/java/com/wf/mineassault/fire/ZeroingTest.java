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
    static final Zeroing.Flight F = Zeroing.Flight.unpowered(SPEED, DECAY, G);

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
                Zeroing.Solution z = Zeroing.solve(aim, 0.02, -0.065, range, F);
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
            Zeroing.Solution z = Zeroing.solve(aim, o, range, F);
            assertTrue(march(o, z.dir().scale(SPEED), aim, range).distanceTo(aim.scale(range)) < 1e-4, "range " + range);
            assertEquals(o, z.origin());
        }
        Zeroing.Solution pack = Zeroing.solve(aim, 0, -0.065, 100, F);
        double miss = march(o, pack.dir().scale(SPEED), aim, 100).distanceTo(aim.scale(100));
        assertTrue(miss > 0.19 && miss < 0.2, "pack height from the drawn muzzle: " + miss);
    }

    /** Bore offset in the sight frame: right = aim x up, up = right x aim. */
    @Test
    void boreOffsetFrame() {
        Zeroing.Solution z = Zeroing.solve(new Vec3(0, 0, 1), 0.03, -0.06, 100, F);
        assertEquals(-0.03, z.origin().x, 1e-12, "facing +z: right = -x");
        assertEquals(-0.06, z.origin().y, 1e-12);
        assertEquals(0, z.origin().z, 1e-12);
    }

    /** Beyond reach => sight line itself. */
    @Test
    void unreachableKeepsAim() {
        Vec3 aim = new Vec3(0, 0, 1);
        Zeroing.Solution z = Zeroing.solve(aim, 0, -0.06, 800, Zeroing.Flight.unpowered(0.5, v -> 0.5, G));
        assertEquals(aim, z.dir());
        assertEquals(0, z.angular().radians(), 1e-12);
    }

    @Test
    void sightFlexChangesTheZeroTargetAndAngularMatrix() {
        Vec3 sight = new Vec3(0, 0, 1);
        Vec3 origin = new Vec3(0.02, -0.06, 0.7);
        Vec3 shifted = SightDynamics.ray(sight, 0.2F, -0.1F);
        Zeroing.Solution z = Zeroing.solveWithSightError(sight, origin, 100, F, 0.2F, -0.1F);
        Vec3 hit = march(origin, z.dir().scale(SPEED), shifted, 100);
        assertTrue(hit.distanceTo(shifted.scale(100)) < 1e-4);
        Vector3d turned = z.transform().transformDirection(new Vector3d(sight.x, sight.y, sight.z));
        assertEquals(z.dir().x, turned.x, 1e-12);
        assertEquals(z.dir().y, turned.y, 1e-12);
        assertEquals(z.dir().z, turned.z, 1e-12);
    }

    /** RPG-7-like ({@code tz_tacz:round/rpg_rocket}): 115 m/s, 430 m/s^2 for 9 ticks, quadratic drag. */
    static final Zeroing.Flight ROCKET = new Zeroing.Flight(115 / 20.0, v -> Math.max(1 - 7.899164e-4 * v, 0), G,
            430 / 400.0, 9);

    /** {@code RocketEntity.tick} copied: thrust along the float-rotation look vector after the move, ticks 1..burn. */
    static Vec3 marchRocket(Vec3 from, Vec3 dir, Vec3 aim, double range) {
        float yRot = (float) (net.minecraft.util.Mth.atan2(-dir.x, dir.z) * net.minecraft.util.Mth.RAD_TO_DEG);
        float xRot = (float) (net.minecraft.util.Mth.atan2(-dir.y, Math.sqrt(dir.x * dir.x + dir.z * dir.z))
                * net.minecraft.util.Mth.RAD_TO_DEG);
        float f = xRot * (float) (Math.PI / 180.0), f1 = -yRot * (float) (Math.PI / 180.0);
        Vec3 nose = new Vec3(net.minecraft.util.Mth.sin(f1) * net.minecraft.util.Mth.cos(f),
                -net.minecraft.util.Mth.sin(f), net.minecraft.util.Mth.cos(f1) * net.minecraft.util.Mth.cos(f));
        Vec3 p = from, v = dir.scale(ROCKET.speed());
        for (int age = 1; age < 10_000; age++) {
            Vec3 n = p.add(v);
            if (n.dot(aim) >= range) {
                return p.add(v.scale((range - p.dot(aim)) / (n.dot(aim) - p.dot(aim))));
            }
            p = n;
            double k = ROCKET.decay().applyAsDouble(v.length());
            v = new Vec3(v.x * k, v.y * k - G, v.z * k);
            if (age <= ROCKET.burn()) {
                v = v.add(nose.scale(ROCKET.accel()));
            }
        }
        throw new AssertionError("never reached " + range);
    }

    /** Motor rounds. Look vector = Mth.sin table (65536 steps) => hit steps ~1 cm at 200 m in d. */
    @Test
    void rocketMeetsTheSightLineAtZero() {
        for (double pitch : new double[]{-10, 0, 15}) {
            Vec3 aim = Vec3.directionFromRotation((float) pitch, 140).normalize();
            for (double range : new double[]{200, 500}) {
                Zeroing.Solution z = Zeroing.solve(aim, 0.03, -0.04, range, ROCKET);
                double miss = marchRocket(z.origin(), z.dir(), aim, range).distanceTo(aim.scale(range));
                assertTrue(miss < 0.03, pitch + " / " + range + ": " + miss);
            }
        }
    }

    /**
     * Ladder: launch in the sight frame == level solve, any slope; level => free solve. Bore right of the sight =>
     * converges left.
     */
    @Test
    void ladderTurnsWithTheSightFrame() {
        Vec3 local = new Vec3(0.05, -0.08, 0.4);
        Vec3 level = Zeroing.ladderLocal(local, 150, ROCKET);
        assertTrue(level.x < 0 && level.y > 0, level.toString());
        for (double pitch : new double[]{-25, 0, 20}) {
            Vec3 aim = Vec3.directionFromRotation((float) pitch, 60).normalize();
            Vec3 right = aim.cross(new Vec3(0, 1, 0)).normalize(), up = right.cross(aim);
            Vec3 o = right.scale(local.x).add(up.scale(local.y)).add(aim.scale(local.z));
            Vec3 d = Zeroing.ladder(aim, o, 150, ROCKET, 0, 0).dir();
            assertEquals(level.x, d.dot(right), 1e-9, "pitch " + pitch);
            assertEquals(level.y, d.dot(up), 1e-9, "pitch " + pitch);
            assertEquals(level.z, d.dot(aim), 1e-9, "pitch " + pitch);
            if (pitch == 0) {
                double diff = Zeroing.solve(aim, o, 150, ROCKET).dir().distanceTo(d);
                assertTrue(diff < 1e-4, "level, yaw 60 (look vector rounding): " + diff);
            } else {
                assertTrue(marchRocket(o, d, aim, 150).distanceTo(aim.scale(150)) > 0.01, "no slope compensation");
            }
        }
    }

    @Test
    void bench() {
        Vec3 aim = Vec3.directionFromRotation(-3, 0);
        double sink = 0;
        for (int i = 0; i < 20_000; i++) {
            sink += Zeroing.solve(aim, 0, -0.065, 800, F).dir().y;
        }
        long t0 = System.nanoTime();
        int n = 20_000;
        for (int i = 0; i < n; i++) {
            sink += Zeroing.solve(aim, 0, -0.065, 100 + i % 8 * 100, F).dir().y;
        }
        double us = (System.nanoTime() - t0) / 1e3 / n;
        System.out.printf("Zeroing.solve 100..800 m: %.2f us/shot (%s)%n", us, sink);
        assertTrue(us < 50, us + " us");
    }
}
