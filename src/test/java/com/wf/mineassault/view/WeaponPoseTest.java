package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunDef;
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

    @Test
    void anchoredRecoilMovesAboutTheButtWithinTravelLimitAtHipAboutTheEyeAtAds() {
        Vector3f b = new Vector3f(0, -0.1F, 0.6F);
        Quaternionf kick = new Quaternionf().rotateY((float) Math.toRadians(20));
        for (float ads : new float[] {0, 1}) {
            Matrix4f eye = new WeaponPose().pose(new Matrix4f(), b, b, ads, 0, 0, 0, ZERO,
                    new Quaternionf(), kick, false, new Matrix4f());
            Matrix4f anchored = new WeaponPose().pose(new Matrix4f(), b, b, ads, 0, 0, 0, ZERO,
                    new Quaternionf(), kick, true, new Matrix4f());
            float moved = eye.transformPosition(new Vector3f(b)).distance(anchored.transformPosition(new Vector3f(b)));
            if (ads == 0) {
                assertTrue(moved > 0.02F && moved <= WeaponPose.RECOIL_PIVOT_TRAVEL + 1e-5F, "butt travel " + moved);
            } else {
                assertTrue(moved < 1e-6F, "ADS butt travel " + moved);
            }
        }
    }

    static Matrix4f ads(Vector3f buttAds) {
        return WeaponPose.ads(aligned(), 0.04F, BUTT, new Matrix4f(), buttAds);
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

    /** Metric, sight line on the axis, every point on its {@code aligned} eye ray (pack sight picture kept). */
    @Test
    void adsPlacementIsMetricAndKeepsTheAlignedPicture() {
        Vector3f b = new Vector3f();
        Matrix4f p = ads(b);
        assertEquals(0.04F, (float) Math.cbrt(p.determinant3x3()), 1e-6F, "metres per unit");
        for (float x : new float[]{-10, 0, 7}) {
            Vector3f v = p.transformPosition(new Vector3f(x, 2, 0));
            assertEquals(0, v.x, 1e-6F, "sight line on the axis");
            assertEquals(0, v.y, 1e-6F);
        }
        for (Vector3f m : new Vector3f[]{new Vector3f(BUTT), new Vector3f(MUZZLE), new Vector3f(-3, 4, 1)}) {
            Vector3f a = aligned().transformPosition(new Vector3f(m)), v = p.transformPosition(new Vector3f(m));
            assertEquals(0, a.cross(v, new Vector3f()).length(), 1e-6F, "off the aligned eye ray: " + m);
        }
        assertTrue(p.transformPosition(new Vector3f(BUTT)).distance(b) < 1e-6F);
    }

    /**
     * Recoil lead about the eye: every point keeps its eye distance; barrel = {@code Q_r Q} = total offset;
     * rotated about the butt instead => receiver toward the eye.
     */
    @Test
    void recoilLeadTurnsAboutTheEye() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        Quaternionf aim = new Quaternionf().rotateY(0.02F);
        Quaternionf total = new Quaternionf().rotateX(0.45F).mul(aim);
        Quaternionf rec = WeaponPose.recoil(total, aim, new Quaternionf());
        WeaponPose w = new WeaponPose();
        Matrix4f still = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, aim, new Quaternionf(), new Matrix4f());
        Matrix4f kicked = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, aim, rec, new Matrix4f());
        for (Vector3f v : new Vector3f[]{new Vector3f(MUZZLE), new Vector3f(BUTT), new Vector3f(0, 2, 0)}) {
            assertEquals(still.transformPosition(new Vector3f(v)).length(),
                    kicked.transformPosition(new Vector3f(v)).length(), 1e-5F, "eye distance of " + v);
        }
        Vector3f d = kicked.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).normalize();
        assertTrue(d.distance(total.transform(new Vector3f(0, 0, -1))) < 1e-5F, "barrel = total offset");
    }

    /**
     * Shouldered iff the body is at least {@code STOCKED_M} long or has an authored stock; else the pistol pocket
     * (MP5K, MAC-10); pack {@code hold} wins both ways.
     */
    @Test
    void pocketFollowsTheBodyLengthStockAndHold() {
        assertEquals(WeaponPose.STAND, WeaponPose.pocket(0.95F, false, null));
        assertEquals(WeaponPose.STAND, WeaponPose.pocket(WeaponPose.STOCKED_M, false, null));
        assertEquals(WeaponPose.PISTOL, WeaponPose.pocket(0.19F, false, null));
        assertEquals(WeaponPose.PISTOL, WeaponPose.pocket(0.35F, false, null));
        assertEquals(WeaponPose.STAND, WeaponPose.pocket(0.35F, true, null), "short with a stock: shouldered");
        assertEquals(WeaponPose.PISTOL, WeaponPose.pocket(0.6F, true, GunDef.Hold.PISTOL));
        assertEquals(WeaponPose.STAND, WeaponPose.pocket(0.2F, false, GunDef.Hold.SHOULDER));
    }

    @Test
    void pistolGripStartsAtTheHandThenSweepsAboutTheShoulder() {
        Vector3f butt = new Vector3f(0, -0.02F, 0.1F);
        Vector3f grip = new Vector3f(0.03F, -0.08F, -0.12F);
        Quaternionf freeAim = new Quaternionf().rotateY((float) Math.toRadians(12));
        WeaponPose pose = new WeaponPose();
        Matrix4f straight = pose.pose(new Matrix4f(), butt, grip, WeaponPose.RUN_PIVOT, WeaponPose.PISTOL, 0, 0, 0, 0,
                ZERO, new Quaternionf(), new Quaternionf(), false, new Matrix4f());
        assertTrue(straight.transformPosition(new Vector3f(grip)).distance(WeaponPose.PISTOL) < 1e-5F);
        Vector3f shoulder = new Vector3f(WeaponPose.PISTOL).add(WeaponPose.PISTOL_SHOULDER);
        Matrix4f turned = pose.pose(new Matrix4f(), butt, grip, WeaponPose.RUN_PIVOT, WeaponPose.PISTOL, 0, 0, 0, 0,
                ZERO, freeAim, new Quaternionf(), false, new Matrix4f());
        assertTrue(pose.pivot.distance(shoulder) < 1e-5F, "shoulder stays planted");
        assertTrue(turned.transformPosition(new Vector3f(grip)).distance(WeaponPose.PISTOL) > 0.09F,
                "hand and gun move around the shoulder");
        assertTrue(turned.transformPosition(new Vector3f(0, 0, -0.35F))
                .distance(straight.transformPosition(new Vector3f(0, 0, -0.35F))) > 0.13F);
    }

    @Test
    void pistolGripAndStockedButtStayAtTheirPocketsWithOffsetModelOrigins() {
        Vector3f pistolOrigin = new Vector3f(8.4F, -3.1F, 12.7F);
        Vector3f pistolGrip = new Vector3f(pistolOrigin).add(0.025F, -0.04F, -0.31F);
        Vector3f pistolButt = new Vector3f(pistolOrigin).add(0, -0.06F, 0.02F);
        WeaponPose pistol = new WeaponPose();
        Matrix4f pistolPose = pistol.pose(new Matrix4f(), pistolButt, pistolGrip, WeaponPose.RUN_PIVOT, WeaponPose.PISTOL, 0, 0, 0, 0,
                ZERO, new Quaternionf(), new Quaternionf(), false, new Matrix4f());
        assertTrue(pistolPose.transformPosition(new Vector3f(pistolGrip)).distance(WeaponPose.PISTOL) < 1e-5F,
                "pistol's authored grip, not its displaced model origin, lands at the hand pocket");

        Vector3f rifleOrigin = new Vector3f(-11.2F, 6.3F, -17.8F);
        Vector3f rifleButt = new Vector3f(rifleOrigin).add(0, -0.08F, 0.27F);
        WeaponPose rifle = new WeaponPose();
        Matrix4f rifleAligned = new Matrix4f().translation(-rifleButt.x, -rifleButt.y, -rifleButt.z);
        Matrix4f riflePose = rifle.pose(rifleAligned, new Vector3f(), null, WeaponPose.RUN_PIVOT, WeaponPose.STAND, 0, 0, 0, 0,
                ZERO, new Quaternionf(), new Quaternionf(), true, new Matrix4f());
        assertTrue(riflePose.transformPosition(new Vector3f(rifleButt)).distance(WeaponPose.STAND) < 1e-5F,
                "stocked weapon's butt, not its displaced model origin, lands at the shoulder pocket");
    }

    /** Hip offset moves the hip gun by itself, nothing at full ADS. */
    @Test
    void hipOffsetIsASmallCorrection() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Quaternionf q = new Quaternionf();
        Matrix4f hip0 = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, q, q, new Matrix4f());
        Vector3f off = new Vector3f(0.01F, -0.02F, 0.03F);
        Matrix4f hip2 = w.pose(pAds, b, new Vector3f(POCKET).add(off), 0, 0, 0, 0, ZERO, q, q, new Matrix4f());
        Vector3f m0 = hip0.transformPosition(new Vector3f(MUZZLE)), m2 = hip2.transformPosition(new Vector3f(MUZZLE));
        assertTrue(m2.sub(m0).distance(off) < 1e-5F, "muzzle moved by the offset");
        Matrix4f ads0 = w.pose(pAds, b, POCKET, 1, 0, 0, 0, ZERO, q, q, new Matrix4f());
        Matrix4f ads2 = w.pose(pAds, b, new Vector3f(POCKET).add(off), 1, 0, 0, 0, ZERO, q, q, new Matrix4f());
        assertTrue(ads0.equals(ads2, 1e-6F), "full ADS: hip offset gone");
    }

    @Test
    void hipOffsetIsClamped() {
        Vector3f o = new Vector3f();
        assertTrue(WeaponPose.clampOffset(new Vector3f(0.3F, -0.2F, 0.05F), o));
        assertEquals(new Vector3f(GunDef.Pose.HIP_OFFSET_MAX, -GunDef.Pose.HIP_OFFSET_MAX, 0.05F), o);
        assertTrue(!WeaponPose.clampOffset(new Vector3f(0.01F, 0, -0.1F), o));
    }

    /** Hand projection: same x / y image as the world's (FOV, aspect); near 0.5 mm keeps what 0.05 cut. */
    @Test
    void handProjectionKeepsTheImage() {
        Matrix4f world = new Matrix4f().perspective((float) Math.toRadians(70), 16 / 9F, 0.05F, 512);
        Matrix4f hand = WeaponPose.handProjection(70, 16 / 9F, WeaponPose.HAND_NEAR, new Matrix4f());
        for (Vector3f v : new Vector3f[]{new Vector3f(0.1F, -0.2F, -0.6F), new Vector3f(-0.4F, 0.1F, -1.9F)}) {
            Vector3f a = world.transformProject(new Vector3f(v)), c = hand.transformProject(new Vector3f(v));
            assertEquals(a.x, c.x, 1e-5F);
            assertEquals(a.y, c.y, 1e-5F);
            assertTrue(c.z > -1 && c.z < 1, "inside the hand depth range: " + v);
        }
        Vector3f close = hand.transformProject(new Vector3f(0, 0, -0.01F));
        assertTrue(close.z > -1, "1 cm drawn by the hand pass");
        assertTrue(world.transformProject(new Vector3f(0, 0, -0.01F)).z < -1, "world near plane cuts it");
    }

    /** Near: 0.5 mm at hip; at full ADS through the blocker, moved with the wall pull; none => 0.5 mm. */
    @Test
    void handNearCutsOnlyALineOfSightBlocker() {
        assertEquals(WeaponPose.HAND_NEAR, WeaponPose.handNear(0.08F, 0, 0));
        assertEquals(0.08F, WeaponPose.handNear(0.08F, 0, 1), 1e-7F);
        assertEquals(0.04F, WeaponPose.handNear(0.08F, 0, 0.5F), 1e-7F);
        assertEquals(0.05F, WeaponPose.handNear(0.08F, 0.03F, 1), 1e-7F, "pulled");
        assertEquals(WeaponPose.HAND_NEAR, WeaponPose.handNear(0, 0, 1), "no blocker");
        assertEquals(WeaponPose.HAND_NEAR, WeaponPose.handNear(0.08F, 0.3F, 1), "pulled past it");
    }

    /**
     * Hip: sight line point above the butt on the pocket, butt fixed under any offset, muzzle sweeps (Arma: rotation
     * about the shoulder).
     */
    @Test
    void hipOffsetsTurnAboutTheButt() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Vector3f m0 = null;
        for (float deg : new float[]{0, 2, -4}) {
            Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(deg)).rotateX((float) Math.toRadians(deg / 2));
            Matrix4f x = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, q, new Quaternionf(), new Matrix4f());
            Vector3f want = new Vector3f(POCKET).add(b.x, b.y, 0);
            assertTrue(x.transformPosition(new Vector3f(BUTT)).distance(want) < 1e-5F, "butt at " + deg);
            assertTrue(w.butt.distance(want) < 1e-5F);
            if (deg == 0) {
                Vector3f s = x.transformPosition(new Vector3f(BUTT.x, 2, 0));
                assertTrue(s.distance(POCKET) < 1e-5F, "sight line above the butt at the pocket: " + s);
            }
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
        Matrix4f x = new WeaponPose().pose(pAds, b, POCKET, 1, 0.7F, 0, 0, ZERO, q, new Quaternionf(), new Matrix4f());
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
                    new Quaternionf(), new Matrix4f());
            Vector3f d = x.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).normalize();
            assertTrue(d.distance(want) < 1e-5F, "ads " + a + ": " + d);
        }
    }

    @Test
    void wallPullSlidesBack() {
        Vector3f b = new Vector3f();
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Quaternionf q = new Quaternionf();
        Quaternionf r = new Quaternionf();
        Vector3f m0 = w.pose(pAds, b, POCKET, 0, 0, 0, 0, ZERO, q, r, new Matrix4f())
                .transformPosition(new Vector3f(MUZZLE));
        Vector3f m1 = w.pose(pAds, b, POCKET, 0, 0, 0.2F, 0, ZERO, q, r, new Matrix4f())
                .transformPosition(new Vector3f(MUZZLE));
        assertTrue(m1.sub(m0, new Vector3f()).equals(new Vector3f(0, 0, 0.2F), 1e-5F), "pulled 0.2 along +z");
    }

    /** Rifle: low ready == the full sprint carry, sprint adds nothing on top. Pistol: muzzle up, sprint carry gone. */
    @Test
    void wallReadyLowersRiflesAndRaisesPistols() {
        Vector3f b = new Vector3f(), grip = new Vector3f(0, -0.08F, -0.3F);
        Matrix4f pAds = ads(b);
        WeaponPose w = new WeaponPose();
        Quaternionf q = new Quaternionf();
        Matrix4f run = w.pose(pAds, b, POCKET, 0, 1, 0, 0, ZERO, q, q, new Matrix4f());
        for (float sprint : new float[]{0, 0.4F, 1}) {
            assertTrue(run.equals(w.pose(pAds, b, POCKET, 0, sprint, 0, 1, ZERO, q, q, new Matrix4f()), 1e-5F));
            Matrix4f high = w.pose(pAds, b, grip, WeaponPose.RUN_PIVOT, WeaponPose.PISTOL, 0, sprint, 0, -1, ZERO, q, q,
                    false, new Matrix4f());
            assertTrue(high.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).normalize().y > 0.7F);
        }
        assertTrue(run.mul(new Matrix4f(pAds).invert()).transformDirection(new Vector3f(0, 0, -1)).y < 0);
    }

    @Test
    void sprintIsOffTheAimUntilEasedOut() {
        assertTrue(WeaponPose.carryOffAim(1, 0) >= 10);
        assertEquals(0, WeaponPose.carryOffAim(1, 1), "full ADS: no sprint turn");
        assertTrue(WeaponPose.carryOffAim(0.01F, 0) > WeaponPose.OFF_AIM_DEG, "one percent still blocks");
        assertEquals(0, WeaponPose.carryOffAim(0, 0));
    }

    @Test
    void runLiftKeepsShortGunsOnScreen() {
        float tan = (float) Math.tan(Math.toRadians(40));
        assertEquals(0, WeaponPose.runLift(new Vector3f(-0.2F, -0.4F, -0.9F), tan), "long gun: as posed");
        Vector3f stub = new Vector3f(-0.1F, -0.24F, -0.35F);
        float lift = WeaponPose.runLift(stub, tan);
        assertTrue(lift > 0 && lift < WeaponPose.RUN_LIFT_MAX, "lift " + lift);
        assertEquals(-WeaponPose.RUN_VISIBLE, (stub.y + lift - WeaponPose.RUN_DIP) / (lift - stub.z) / tan, 1e-4F);
        assertEquals(WeaponPose.RUN_LIFT_MAX, WeaponPose.runLift(new Vector3f(0, -1, -0.3F), tan), "capped");
    }

    @Test
    void swingTurnsAboutPivot() {
        Vector3f pivot = new Vector3f(0.1F, -0.2F, -0.3F);
        Matrix4f x = WeaponPose.swing(new Matrix4f(), pivot, 2, 0, 0, new Matrix4f());
        assertEquals(0, x.transformPosition(new Vector3f(pivot)).distance(pivot), 1e-6);
        assertTrue(x.transformDirection(new Vector3f(0, 0, -1)).x < 0, "yaw + = muzzle left");
        x = WeaponPose.swing(new Matrix4f(), pivot, 0, 0, 2, new Matrix4f());
        assertEquals(0, x.transformPosition(new Vector3f(pivot)).distance(pivot), 1e-6);
        assertTrue(x.transformDirection(new Vector3f(0, 1, 0)).x > 0, "roll + = clockwise");
        x = WeaponPose.swing(new Matrix4f(), pivot, 0, 2, 0, new Matrix4f());
        assertTrue(x.transformDirection(new Vector3f(0, 0, -1)).y > 0, "pitch + = muzzle up");
    }

    @Test
    void seatGripSlidesPistolBackByTheExcessDepth() {
        float depth = WeaponPose.PISTOL_ADS_GRIP_DEPTH;
        Matrix4f p = new Matrix4f().translation(0, 0, -0.1F);
        Vector3f hip = new Vector3f(), butt = new Vector3f(0, 0, 1);
        assertEquals(0.5F, WeaponPose.seatGrip(p, new Vector3f(), hip, butt, 0.2F), 1e-6F);
        assertEquals(-depth, hip.z, 1e-6F);
        assertEquals(1 - (depth - 0.1F), butt.z, 1e-6F);
        assertEquals(-depth, p.m32(), 1e-6F);
        p.translation(0, 0, -0.1F);
        assertEquals(0, WeaponPose.seatGrip(p, new Vector3f(), hip, butt, 0), 0);
    }

    @Test
    void seatGripKeepsAShallowGrip() {
        Matrix4f p = new Matrix4f().translation(0, 0, -0.5F);
        Vector3f hip = new Vector3f(), butt = new Vector3f(0, 0, 1);
        assertEquals(0.2F, WeaponPose.seatGrip(p, new Vector3f(), hip, butt, 0.2F), 0);
        assertEquals(-0.5F, hip.z, 0);
        assertEquals(1, butt.z, 0);
        assertEquals(-0.5F, p.m32(), 0);
    }

    /** Hip picture is the same at every FOV setting; aimed, the gun shares the world's projection. */
    @Test
    void gunFovIgnoresTheSettingAtTheHip() {
        for (float setting : new float[]{30, 70, 90, 110}) {
            assertEquals(70, WeaponPose.handFov(setting, setting, 0), 1e-3F);
            assertEquals(77, WeaponPose.handFov(setting * 1.1F, setting, 0), 1e-3F);
            assertEquals(20, WeaponPose.handFov(20, setting, 1), 1e-3F);
        }
    }

    @Test
    void drawnPointLandsOnItsPixelInTheWorld() {
        Vector3f gun = new Vector3f(0.2F, -0.15F, -0.9F);
        Vector3f world = new Vector3f(gun).mul(1, 1, WeaponPose.worldDepth(70, 110));
        Vector3f a = WeaponPose.handProjection(70, 1.78F, 0.05F, new Matrix4f()).transformProject(gun);
        Vector3f b = WeaponPose.handProjection(110, 1.78F, 0.05F, new Matrix4f()).transformProject(world);
        assertEquals(a.x, b.x, 1e-5F);
        assertEquals(a.y, b.y, 1e-5F);
    }
}
