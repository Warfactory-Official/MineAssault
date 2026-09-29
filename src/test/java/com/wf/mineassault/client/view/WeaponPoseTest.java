package com.wf.mineassault.client.view;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeaponPoseTest {
    static final Vector3f POCKET = new Vector3f(0.075F, -0.19F, 0.02F);
    static final Vector3f ZERO = new Vector3f();

    /** Aligned viewmodel (units 0.5 / model unit): sight line = model x axis at y 2, butt at x -12, y -2. */
    static Matrix4f aligned() {
        return new Matrix4f().rotateY((float) Math.PI / 2).scale(0.5F).translate(0, -2, 0);
    }

    static final Vector3f BUTT = new Vector3f(-12, -2, 0);
    static final Vector3f MUZZLE = new Vector3f(12, -0.5F, 0);

    static Matrix4f ads(Vector3f buttAds) {
        return WeaponPose.ads(aligned(), 0.04F, BUTT, POCKET.z, new Matrix4f(), buttAds);
    }

    /**
     * Drawn barrel == server shot direction: {@code C(cam) Q (0,0,-1) = directionFromRotation(pitch + dp, yaw + dy)};
     * {@code Mth.sin} table error 1e-4.
     */
    @Test
    void offsetMatchesTheServerDirection() {
        Random r = new Random(7);
        for (int i = 0; i < 200; i++) {
            float yaw = r.nextFloat() * 720 - 360, pitch = r.nextFloat() * 170 - 85, roll = r.nextFloat() * 30 - 15;
            float dy = r.nextFloat() * 10 - 5, dp = r.nextFloat() * 10 - 5;
            Quaternionf q = WeaponPose.offset(yaw, pitch, roll, yaw + dy, pitch + dp, roll, new Quaternionf(),
                    new Quaternionf());
            Vector3f d = WeaponPose.camera(yaw, pitch, roll, new Quaternionf()).mul(q).transform(new Vector3f(0, 0, -1));
            Vec3 want = Vec3.directionFromRotation(pitch + dp, yaw + dy).normalize();
            assertEquals(0, d.distance((float) want.x, (float) want.y, (float) want.z), 3e-4F, "case " + i);
        }
    }

    /** Camera turned by its shake (not the gun): Q carries it, barrel still on the player's direction. */
    @Test
    void cameraShakeDoesNotMoveTheBarrelInTheWorld() {
        Quaternionf q = WeaponPose.offset(31, -12, 2, 30, -10, 0, new Quaternionf(), new Quaternionf());
        Vector3f d = WeaponPose.camera(31, -12, 2, new Quaternionf()).mul(q).transform(new Vector3f(0, 0, -1));
        Vec3 want = Vec3.directionFromRotation(-10, 30).normalize();
        assertEquals(0, d.distance((float) want.x, (float) want.y, (float) want.z), 3e-4F);
    }

    @Test
    void adsPlacementIsMetricOnTheAxisWithTheButtAtPocketDepth() {
        Vector3f b = new Vector3f();
        Matrix4f p = ads(b);
        assertEquals(0.04F, (float) Math.cbrt(p.determinant3x3()), 1e-6F, "metres per unit");
        for (float x : new float[]{-10, 0, 7}) {
            Vector3f v = p.transformPosition(new Vector3f(x, 2, 0));
            assertEquals(0, v.x, 1e-6F, "sight line on the axis");
            assertEquals(0, v.y, 1e-6F);
        }
        assertEquals(POCKET.z, b.z, 1e-6F);
        assertTrue(p.transformPosition(new Vector3f(BUTT)).distance(b) < 1e-6F);
    }

    /** Hip: butt pinned on the pocket under any offset, muzzle sweeps (Arma: rotation about the shoulder). */
    @Test
    void hipOffsetsTurnAboutTheButt() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Vector3f m0 = null;
        for (float deg : new float[]{0, 2, -4}) {
            Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(deg)).rotateX((float) Math.toRadians(deg / 2));
            Matrix4f x = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, q, new Matrix4f());
            assertTrue(x.transformPosition(new Vector3f(BUTT)).distance(POCKET) < 1e-5F, "butt at " + deg);
            assertTrue(w.butt.distance(POCKET) < 1e-5F);
            Vector3f m = x.transformPosition(new Vector3f(MUZZLE));
            if (m0 == null) {
                m0 = m;
            } else {
                assertTrue(m.distance(m0) > 0.01F, "muzzle sweeps");
            }
        }
    }

    /** Full ADS: pivot = eye, sight line through the eye along the offset direction. */
    @Test
    void adsOffsetsTurnAboutTheEye() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        Quaternionf q = new Quaternionf().rotateY(0.05F).rotateX(-0.03F);
        Matrix4f x = new WeaponPose().pose(pAds, b, POCKET, 1, 0.7F, 0, 0, ZERO, q, new Matrix4f());
        Vector3f axis = q.transform(new Vector3f(0, 0, -1));
        for (float mx : new float[]{-5, 3, 9}) {
            Vector3f v = x.transformPosition(new Vector3f(mx, 2, 0));
            assertTrue(v.cross(axis, new Vector3f()).length() < 1e-5F, "sight point " + mx + " off the eye ray");
        }
    }

    /** Barrel axis {@code x P_ads^-1 (0,0,-1)} = {@code Q (0,0,-1)} at every ADS weight, pull and sway. */
    @Test
    void barrelIsTheOffsetDirection() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        Quaternionf q = new Quaternionf().rotateY(-0.07F).rotateX(0.02F);
        Vector3f want = q.transform(new Vector3f(0, 0, -1));
        for (float a : new float[]{0, 0.4F, 1}) {
            Matrix4f x = new WeaponPose().pose(pAds, b, POCKET, a, 0, 0.2F, 0, new Vector3f(0.01F, -0.004F, 0), q,
                    new Matrix4f());
            Vector3f d = x.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).normalize();
            assertTrue(d.distance(want) < 1e-5F, "ads " + a + ": " + d);
        }
    }

    @Test
    void wallPullSlidesBackAndTiltPointsDown() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Quaternionf q = new Quaternionf();
        Vector3f m0 = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, q, new Matrix4f()).transformPosition(new Vector3f(MUZZLE));
        Vector3f m1 = w.pose(pAds, b, POCKET, 0, 0, 0.2F, 0, ZERO, q, new Matrix4f()).transformPosition(new Vector3f(MUZZLE));
        assertTrue(m1.sub(m0, new Vector3f()).equals(new Vector3f(0, 0, 0.2F), 1e-5F), "pulled 0.2 along +z");
        Matrix4f t = w.pose(pAds, b, POCKET, 0, 0, 0, 30, ZERO, q, new Matrix4f());
        Vector3f d = t.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).normalize();
        assertEquals(-Math.sin(Math.toRadians(30)), d.y, 1e-5, "tilted 30 deg down");
    }

    /** Scale about the eye: every projected point unchanged; nearest point pushed past the near plane. */
    @Test
    void nearScaleKeepsTheImageAndClearsTheNearPlane() {
        Vector3f b = new Vector3f();
        Matrix4f x = new WeaponPose().pose(ads(b), b, POCKET, 0, 0, 0, 0, ZERO, new Quaternionf(), new Matrix4f());
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9F, WeaponPose.NEAR, 512);
        float depth = 0.02F;
        float s = WeaponPose.nearScale(depth);
        assertTrue(depth * s >= 2 * WeaponPose.NEAR - 1e-6F, "cleared: " + depth * s);
        for (Vector3f v : new Vector3f[]{new Vector3f(MUZZLE), new Vector3f(0, 2, 0), new Vector3f(5, -3, 1)}) {
            Vector3f a = proj.transformProject(x.transformPosition(new Vector3f(v)));
            Vector3f c = proj.transformProject(new Matrix4f().scaling(s).mul(x).transformPosition(new Vector3f(v)));
            assertEquals(a.x, c.x, 1e-5F);
            assertEquals(a.y, c.y, 1e-5F);
        }
        assertEquals(1, WeaponPose.nearScale(0.5F), "far enough: unscaled");
        assertEquals(WeaponPose.MAX_SCALE, WeaponPose.nearScale(-0.1F), "behind the eye: capped");
    }

    /** View bob translated in {@code base}: the eye-scaled gun projects where the unscaled one does. */
    @Test
    void drawnScaleKeepsTheViewBob() {
        Vector3f b = new Vector3f();
        Matrix4f x = new WeaponPose().pose(ads(b), b, POCKET, 0, 0, 0, 0, ZERO, new Quaternionf(), new Matrix4f());
        Matrix4f base = new Matrix4f().translate(0.05F, -0.1F, 0).rotateZ(0.02F).rotateX(0.03F);
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9F, WeaponPose.NEAR, 512);
        Matrix4f drawn = WeaponPose.drawn(base, WeaponPose.MAX_SCALE, x, new Matrix4f());
        for (Vector3f v : new Vector3f[]{new Vector3f(MUZZLE), new Vector3f(0, 2, 0), new Vector3f(BUTT)}) {
            Vector3f want = proj.transformProject(new Matrix4f(base).mul(x).transformPosition(new Vector3f(v)));
            Vector3f got = proj.transformProject(drawn.transformPosition(new Vector3f(v)));
            assertEquals(want.x, got.x, 1e-5F, "x of " + v);
            assertEquals(want.y, got.y, 1e-5F, "y of " + v);
        }
    }

    /** Cap: muzzle lands on NDC y = -VISIBLE; no cap when far enough; 0 when off screen untilted. */
    @Test
    void tiltCapKeepsTheMuzzleOnScreen() {
        Vector3f butt = new Vector3f(0.075F, -0.19F, 0.4F);
        Vector3f muzzle = new Vector3f(0.075F, -0.12F, -0.5F);
        float tan = (float) Math.tan(Math.toRadians(35));
        float cap = WeaponPose.tiltCap(butt, muzzle, tan, 60);
        assertTrue(cap > 5 && cap < 60, "cap " + cap);
        float a = (float) Math.toRadians(cap);
        float ry = muzzle.y - butt.y, rz = muzzle.z - butt.z;
        float y = butt.y + ry * (float) Math.cos(a) + rz * (float) Math.sin(a);
        float z = butt.z + rz * (float) Math.cos(a) - ry * (float) Math.sin(a);
        assertEquals(-WeaponPose.VISIBLE, y / -z / tan, 1e-3F, "muzzle at the floor");
        Matrix4f t = new Matrix4f().translation(butt).rotateX(-a).translate(-butt.x, -butt.y, -butt.z);
        Vector3f m = t.transformPosition(new Vector3f(muzzle));
        assertEquals(y, m.y, 1e-5F, "same turn as the pose");
        assertEquals(z, m.z, 1e-5F);
        assertEquals(60, WeaponPose.tiltCap(butt, muzzle, 100, 60), "wide view: uncapped");
        assertEquals(0, WeaponPose.tiltCap(butt, new Vector3f(0, -0.6F, -0.5F), tan, 60), "off screen untilted");
    }

    @Test
    void sprintIsOffTheAimUntilEasedOut() {
        assertTrue(WeaponPose.sprintOffAim(1, 0) > 28);
        assertEquals(0, WeaponPose.sprintOffAim(1, 1), "full ADS: no sprint turn");
        assertTrue(WeaponPose.sprintOffAim(0.01F, 0) > WeaponPose.OFF_AIM_DEG, "one percent still blocks");
        assertEquals(0, WeaponPose.sprintOffAim(0, 0));
    }
}
