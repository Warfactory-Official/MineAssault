package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunAnimator;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HandFrameTest {
    static final HandFrame.Wall NO_WALL = h -> { };
    static final Vector3f POCKET = new Vector3f(0.075F, -0.19F, 0.02F);

    final Matrix4f view = new Matrix4f(), base = new Matrix4f().translation(0.01F, 0.02F, 0.03F);
    final Matrix4f pAds = new Matrix4f();
    final Vector3f butt = new Vector3f(), grip = new Vector3f(0.01F, -0.05F, 0.1F);
    final float[] offset = new float[2], lead = new float[2];
    final HandFrame h;
    final HandFrame.In in = new HandFrame.In();

    HandFrameTest() {
        pAds.set(WeaponPoseTest.ads(butt));
        h = new HandFrame(view, base, pAds, butt, grip, new Vector3f(WeaponPose.RUN_PIVOT), POCKET, offset, lead);
        in.sample = new GunAnimator.Sample();
        in.kick = new Vector3f();
        in.walkShift = new Vector3f();
        in.bore = new Vector3f();
        in.turnLag = new Vector2f();
        in.leadDrop = (x, tan) -> 0;
        in.anchored = true;
    }

    void shoulder(float w) {
        in.shoulder = w;
    }

    Vector3f at(Matrix4f m, Vector3f p) {
        return m.transformPosition(new Vector3f(p));
    }

    void assertNear(Matrix4f a, Matrix4f b, float eps) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                assertEquals(a.get(c, r), b.get(c, r), eps, "m" + c + r);
            }
        }
    }

    @Test
    void hipSeatsTheButtDepthInThePocketAdsSeatsTheSightEye() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        assertEquals(0, at(h.x, WeaponPoseTest.BUTT).distance(new Vector3f(butt.x + POCKET.x, butt.y + POCKET.y,
                POCKET.z)), 1e-5F);
        in.ads = 1;
        h.decide(in, NO_WALL);
        assertNear(h.x, pAds, 1e-6F);
    }

    @Test
    void viewIsBaseTimesPose() {
        in.ads = 0.3F;
        h.decide(in, NO_WALL);
        assertNear(view, new Matrix4f(base).mul(h.x), 1e-6F);
        assertNear(h.baseInverse, base.invertAffine(new Matrix4f()), 1e-6F);
    }

    @Test
    void pistolHoldSeatsTheGripInThePocket() {
        in.pistolHold = true;
        in.ads = 0;
        h.decide(in, NO_WALL);
        assertEquals(0, at(h.x, pAds.invertAffine(new Matrix4f()).transformPosition(new Vector3f(grip))).distance(POCKET), 1e-5F);
    }

    @Test
    void sprintMovesTheHipPoseNotAds() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f idle = new Matrix4f(h.x);
        in.sprint = 1;
        h.decide(in, NO_WALL);
        assertTrue(at(idle, WeaponPoseTest.BUTT).distance(at(h.x, WeaponPoseTest.BUTT)) > 1e-3F);
        in.ads = 1;
        h.decide(in, NO_WALL);
        assertNear(h.x, pAds, 1e-6F);
    }

    @Test
    void drivenSprintClipTakesTheCarryOutOfThePose() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f idle = new Matrix4f(h.x);
        in.sprint = 1;
        in.sprintDriven = true;
        in.sample.sprintClip = "run";
        in.sample.sprintWeight = 1;
        h.decide(in, NO_WALL);
        assertNear(h.x, idle, 1e-6F);
        in.sample.sprintWeight = 0;
        h.decide(in, NO_WALL);
        assertTrue(at(idle, WeaponPoseTest.BUTT).distance(at(h.x, WeaponPoseTest.BUTT)) > 1e-3F);
    }

    @Test
    void kickAndWalkShiftAddToTheSway() {
        in.kick = new Vector3f(0, 0, 0.1F);
        in.walkShift = new Vector3f(0.02F, 0, 0);
        h.decide(in, NO_WALL);
        assertEquals(0.02F, h.sway.x, 1e-6F);
        assertEquals(0.1F, h.sway.z, 1e-6F);
        assertEquals(0.1F, h.kick.z, 1e-6F);
    }

    @Test
    void wallPullIsAppliedAndLiftsTheAdsNearPlane() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f free = new Matrix4f(h.x);
        in.ads = 0.5F;
        in.adsCut = 0.4F;
        h.decide(in, w -> {
            w.pull = 0.1F;
            w.tiltDrawn = 0;
        });
        assertEquals(0.5F * (0.4F - 0.1F), h.handNear, 1e-6F);
        in.ads = 0;
        h.decide(in, w -> w.pull = 0.1F);
        assertEquals(free.m32() + 0.1F, h.x.m32(), 1e-6F);
    }

    @Test
    void wallSeesTheUnpulledPoseUnderThisFramesSway() {
        in.kick = new Vector3f(0, 0, 0.1F);
        float[] seen = new float[1];
        h.decide(in, w -> seen[0] = w.pose(0, 0, 0, new Matrix4f()).m32());
        assertEquals(h.x.m32(), seen[0], 1e-6F);
        assertEquals(0.1F, h.sway.z, 1e-6F);
    }

    @Test
    void offsetsRotateTheAimNotTheLead() {
        h.decide(in, NO_WALL);
        assertEquals(0, h.qOff.angle(), 1e-6F);
        offset[0] = 2;
        in.camYaw = in.viewYaw = 30;
        h.decide(in, NO_WALL);
        assertEquals(Math.toRadians(2), h.qOff.angle(), 1e-4F);
        assertEquals(Math.toRadians(2), h.qAim.angle(), 1e-4F);
        assertEquals(0, h.qRec.angle(), 1e-6F);
        lead[0] = 2;
        h.decide(in, NO_WALL);
        assertEquals(0, h.qAim.angle(), 1e-4F);
        assertEquals(Math.toRadians(2), h.qRec.angle(), 1e-4F);
    }

    @Test
    void shoulderSwapMirrorsArmGunPastHalf() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f right = new Matrix4f(view);
        assertSame(view, h.armGun);

        shoulder(0.4F);
        h.decide(in, NO_WALL);
        assertSame(view, h.armGun);
        assertTrue(at(right, WeaponPoseTest.BUTT).distance(at(view, WeaponPoseTest.BUTT)) > 1e-3F);

        shoulder(1);
        h.decide(in, NO_WALL);
        assertNotSame(view, h.armGun);
        assertTrue(at(right, WeaponPoseTest.BUTT).distance(at(view, WeaponPoseTest.BUTT)) > 1e-3F);
    }

    @Test
    void fullAdsLeftShoulderKeepsTheSightPicture() {
        in.ads = 1;
        h.decide(in, NO_WALL);
        Matrix4f right = new Matrix4f(view);
        shoulder(1);
        h.decide(in, NO_WALL);
        assertNear(view, right, 1e-5F);
    }

    @Test
    void leadDropLowersTheDrawStartOnly() {
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f idle = new Matrix4f(h.x);
        in.leadDrop = (x, tan) -> 0.5F;
        h.decide(in, NO_WALL);
        assertNear(h.x, idle, 1e-6F);
        in.drawProgress = 0;
        h.decide(in, NO_WALL);
        assertEquals(idle.m31() - 0.5F, h.x.m31(), 1e-6F);
        in.drawProgress = DrawLead.LEAD;
        h.decide(in, NO_WALL);
        assertNear(h.x, idle, 1e-6F);
    }

    @Test
    void portPresentationMovesTheDrawnGunAndItsArmsNeverTheShotPose() {
        h.decide(in, NO_WALL);
        Matrix4f shot = new Matrix4f(h.x), still = new Matrix4f(view);
        Matrix4f aimed = new Matrix4f(h.aimed);
        assertNear(new Matrix4f(base).mul(aimed), still, 1e-5F);
        PortPresentation.Offset present = new PortPresentation.Offset();
        present.turn.set(0, 0, 0.4F);
        present.shift.set(-0.05F, 0.02F, -0.1F);
        in.present = present;
        in.port = new Vector3f(0.02F, 0.01F, -0.1F);
        h.decide(in, NO_WALL);
        assertNear(h.x, shot, 1e-6F);
        assertSame(view, h.armGun);
        assertEquals(0, at(view, new Vector3f(in.port)).sub(at(still, new Vector3f(in.port)))
                .distance(base.transformDirection(new Vector3f(present.shift))), 1e-5F);
        assertEquals(0.4F, h.presented.angle(), 1e-4F);
        // lasers and weapon lights stay on the aimed gun
        assertNear(h.aimed, aimed, 1e-5F);
        present.zero();
        h.decide(in, NO_WALL);
        assertNear(view, still, 1e-6F);
    }

    @Test
    void turnLagRotatesAboutThePivotOnly() {
        Vector3f pivot = new Vector3f(0.05F, -0.1F, -0.2F);
        in.ads = 0;
        h.decide(in, NO_WALL);
        Matrix4f still = new Matrix4f(view);
        in.turnLag = new Vector2f(3, 1);
        h.decide(in, NO_WALL);
        assertNear(view, still, 1e-6F);
        in.turnPivot = pivot;
        h.decide(in, NO_WALL);
        assertEquals(0, at(view, pivot).distance(at(still, pivot)), 1e-5F);
        assertTrue(at(view, new Vector3f(0, 0, -1)).distance(at(still, new Vector3f(0, 0, -1))) > 1e-3F);
    }
}
