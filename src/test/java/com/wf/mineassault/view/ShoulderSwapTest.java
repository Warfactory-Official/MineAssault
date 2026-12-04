package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunPoser;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShoulderSwapTest {
    /** Hip pose: right of the eye, below, ahead, toed in; metres per unit 0.337. */
    private static Matrix4f rest() {
        return new Matrix4f().translation(0.13F, -0.16F, -0.30F).rotateY(0.12F).rotateZ(-0.05F).scale(0.337F);
    }

    /** Input motion in view space: aim-lag yaw about a pivot behind the gun. */
    private static Matrix4f turn() {
        return new Matrix4f().translation(0.13F, -0.16F, 0.1F).rotateY(0.05F).translate(-0.13F, 0.16F, -0.1F);
    }

    private static float yaw(Matrix4f m) {
        Vector3f z = m.getColumn(2, new Vector3f());
        return (float) Math.atan2(z.x, z.z);
    }

    @Test
    void inputMotionKeepsItsSenseOnTheLeftShoulder() {
        Matrix4f rest = rest(), turned = turn().mul(rest()), shifted = new Matrix4f().translation(0.02F, 0, 0).mul(rest());
        Matrix4f leftRest = ShoulderSwap.pose(new Matrix4f(rest), rest, 1);
        float yawResponse = yaw(turned) - yaw(rest);
        assertEquals(yawResponse, yaw(ShoulderSwap.pose(new Matrix4f(turned), rest, 1)) - yaw(leftRest), 1e-3F);
        assertEquals(0.02F, ShoulderSwap.pose(new Matrix4f(shifted), rest, 1).m30() - leftRest.m30(), 2e-3F);
        assertTrue(leftRest.m30() < 0, "rest on the left");
        // swap read from the posed pose mirrors the motion: the reported inverted response
        assertEquals(-yawResponse, yaw(ShoulderSwap.pose(new Matrix4f(turned), 1)) - yaw(leftRest), 1e-3F);
        assertEquals(-0.02F, ShoulderSwap.pose(new Matrix4f(shifted), 1).m30() - leftRest.m30(), 2e-3F);
    }

    /** Full-ADS pose: sight 4 cm off the gun plane, yawed, canted; eye frame -> view origin, looking -z. */
    private static Matrix4f ads() {
        Matrix4f eye = new Matrix4f().translation(0.12F, 0.3F, 0.5F).rotateY(0.04F).rotateZ(0.3F);
        return eye.invertAffine().scaleLocal(0.337F);
    }

    @Test
    void fullAdsSightPictureMatchesTheRightShoulder() {
        Matrix4f ads = ads(), rest = new Matrix4f(ads).mul(ShoulderSwap.plane(ads, 1, new Vector3f(), new Matrix4f()));
        Matrix4f swayed = turn().mul(ads());
        Matrix4f left = ShoulderSwap.pose(new Matrix4f(ads), rest, 1);
        assertTrue(left.equals(ads, 1e-5F), left + " != " + ads + " rest " + rest);
        assertTrue(ShoulderSwap.pose(new Matrix4f(swayed), rest, 1).equals(swayed, 1e-5F));
        // gun-plane mirror (old): sight off the axis
        Matrix4f old = ShoulderSwap.pose(new Matrix4f(ads), ads, 1);
        Vector3f eye = old.mul(new Matrix4f(ads).invertAffine(), new Matrix4f()).getTranslation(new Vector3f());
        assertTrue(eye.length() > 0.01F, eye::toString);
    }

    /** Bore 25 mm left of model x = 0: mirrored hand on a contact lands on the drawn gun's mirror of it about the bore. */
    @Test
    void armsMirrorAboutTheBorePlane() {
        Matrix4f x = rest();
        Vector3f bore = new Vector3f(-0.025F / 0.337F, 0.05F, -0.2F);
        Matrix4f plane = ShoulderSwap.plane(ads(), 0, bore, new Matrix4f());
        assertTrue(plane.equals(new Matrix4f().translation(bore), 1e-6F), plane::toString);
        Matrix4f drawn = ShoulderSwap.pose(new Matrix4f(x), new Matrix4f(x).mul(plane), 1);
        Vector3f grip = new Vector3f(-0.06F / 0.337F, -0.1F, -0.4F);
        Vector3f wrist = ShoulderSwap.mirror(new Matrix4f(drawn), plane).transformPosition(new Vector3f(grip));
        wrist.x = -wrist.x;
        Vector3f onGun = drawn.transformPosition(new Vector3f(2 * bore.x - grip.x, grip.y, grip.z));
        assertTrue(wrist.distance(onGun) < 1e-5F, wrist + " != " + onGun);
    }

    @Test
    void hipPlaneIsTheGunPlane() {
        assertTrue(ShoulderSwap.plane(ads(), 0, new Vector3f(), new Matrix4f()).equals(new Matrix4f(), 1e-6F));
    }

    @Test
    void bodyAndFreePartMotionMirroredMechanismKept() {
        Matrix4f rest = new Matrix4f().translation(0.1F, 0.2F, -0.3F).rotateY(0.2F);
        Matrix4f move = new Matrix4f().translation(0.05F, -0.02F, 0.01F).rotateY(0.3F).rotateZ(0.4F);
        Matrix4f body = new Matrix4f(move).mul(rest);
        // bolt lift: about the bore, handle up on +x
        Matrix4f bolt = new Matrix4f(body).translate(0.04F, 0, 0.1F).rotateZ(1.2F).translate(-0.02F, 0, 0.05F);
        // magazine pulled down and out to +x (free: follows the mirrored hand)
        Matrix4f magRest = new Matrix4f(rest).translate(0, -0.1F, 0.05F);
        Matrix4f magMove = new Matrix4f().translation(0.12F, -0.2F, 0).rotateX(0.3F);
        Matrix4f mag = new Matrix4f(magMove).mul(magRest);
        Matrix4f boltRest = new Matrix4f(rest).translate(0.04F, 0, 0.1F).translate(-0.02F, 0, 0.05F);
        Matrix4f[] palette = {new Matrix4f(body), new Matrix4f(bolt), new Matrix4f(mag)};
        Matrix4f[] restInverse = GunPoser.restInverses(new Matrix4f[]{rest, boltRest, magRest}, new int[]{-1, 0, 0});
        GunPoser.mirrorBody(palette, 0, restInverse, GunPoser.free(new int[]{-1, 0, 0}, 2), -1,
                new Vector3f(), 0, new Matrix4f(), new Matrix4f(), new Vector3f());
        Matrix4f mirrored = ShoulderSwap.mirrorX(new Matrix4f(move)).mul(rest);
        assertTrue(palette[0].equals(mirrored, 1e-5F), palette[0] + " != " + mirrored);
        Matrix4f relBefore = new Matrix4f(body).invertAffine().mul(bolt);
        Matrix4f relAfter = new Matrix4f(palette[0]).invertAffine().mul(palette[1]);
        assertTrue(relAfter.equals(relBefore, 1e-5F), relAfter + " != " + relBefore);
        Matrix4f magMirrored = ShoulderSwap.mirrorX(new Matrix4f(magMove)).mul(magRest);
        assertTrue(palette[2].equals(magMirrored, 1e-5F), palette[2] + " != " + magMirrored);
    }

    /** Held round (bolt action) and en-bloc clip + its rounds (Garand: right hand presses it in off the op rod). */
    @Test
    void partsCarriedByTheWorkingRightHandFollowTheBody() {
        Matrix4f rest = new Matrix4f().translation(0.1F, 0.2F, -0.3F).rotateY(0.2F);
        Matrix4f move = new Matrix4f().translation(0.05F, -0.02F, 0.01F).rotateY(0.3F).rotateZ(0.4F);
        Matrix4f roundRest = new Matrix4f(rest).translate(0, 0.05F, 0.1F);
        Matrix4f clipRest = new Matrix4f(rest).translate(-0.003F, 0.002F, 0.03F);
        Matrix4f clipRoundRest = new Matrix4f(clipRest).translate(0, 0.01F, 0);
        // clip lifted out to the gun's +x and rolled in the right hand, as reloadEmpty at 0.833 s; model space
        Matrix4f partMove = new Matrix4f(rest).translate(0.117F, 0.016F, 0.026F).rotateZ(0.5F)
                .mul(new Matrix4f(rest).invertAffine());
        int[] parents = {-1, 0, 0, 2};
        Matrix4f[] rests = {rest, roundRest, clipRest, clipRoundRest};
        Matrix4f[] restInverse = GunPoser.restInverses(rests, parents);
        boolean[] free = GunPoser.free(parents, 1, 2);
        Matrix4f fix = new Matrix4f();
        Matrix4f[] worked = new Matrix4f[4], idle = new Matrix4f[4];
        worked[0] = new Matrix4f(move).mul(rest);
        for (int i = 1; i < 4; i++) worked[i] = new Matrix4f(move).mul(partMove).mul(rests[i]);
        for (int i = 0; i < 4; i++) idle[i] = new Matrix4f(worked[i]);
        Matrix4f[] unmirrored = {new Matrix4f(worked[0]), new Matrix4f(worked[1]), new Matrix4f(worked[2]),
                new Matrix4f(worked[3])};
        GunPoser.mirrorBody(worked, 0, restInverse, free, -1, new Vector3f(), 0, new Matrix4f(), fix, new Vector3f(),
                1, 0);
        for (int i = 1; i < 4; i++) {
            // hand (unmirrored goal) drawn through the body fix => part rigid with it
            Matrix4f rigid = new Matrix4f(unmirrored[i]).mulLocal(fix);
            assertTrue(worked[i].equals(rigid, 1e-5F), i + ": " + worked[i] + " != " + rigid);
        }
        Matrix4f clipOnBody = new Matrix4f(worked[0]).invertAffine().mul(worked[2]);
        assertTrue(clipOnBody.m30() > 0.05F, "clip on the right (hand) side: " + clipOnBody.m30());
        GunPoser.mirrorBody(idle, 0, restInverse, free, -1, new Vector3f(), 0, new Matrix4f(), new Matrix4f(),
                new Vector3f(), 0, 0);
        for (int i = 1; i < 4; i++) {
            Matrix4f mirrored = ShoulderSwap.mirrorX(new Matrix4f(move).mul(partMove)).mul(rests[i]);
            assertTrue(idle[i].equals(mirrored, 1e-5F), i + ": " + idle[i] + " != " + mirrored);
        }
    }

    @Test
    void triggerHoldPinsTheGripAtRest() {
        Matrix4f rest = new Matrix4f().translation(0.1F, 0.2F, -0.3F).rotateY(0.2F);
        Matrix4f gripRest = new Matrix4f(rest).translate(0, -0.08F, 0.12F);
        Matrix4f move = new Matrix4f().translation(0.02F, 0.1F, 0).rotateX(-0.4F).rotateZ(0.3F);
        Matrix4f[] palette = {new Matrix4f(move).mul(rest), new Matrix4f(move).mul(gripRest)};
        Matrix4f[] restInverse = GunPoser.restInverses(new Matrix4f[]{rest, gripRest}, new int[]{-1, 0});
        Vector3f pivotRest = gripRest.getTranslation(new Vector3f());
        Matrix4f fix = new Matrix4f();
        GunPoser.mirrorBody(palette, 0, restInverse, new boolean[2], 1, pivotRest, 1, new Matrix4f(), fix,
                new Vector3f());
        Vector3f grip = palette[1].getTranslation(new Vector3f());
        assertTrue(grip.distance(pivotRest) < 1e-5F, grip + " != " + pivotRest);
        Matrix4f tilt = ShoulderSwap.mirrorX(new Matrix4f(move));
        assertTrue(palette[0].getNormalizedRotation(new org.joml.Quaternionf())
                .equals(tilt.mul(rest).getNormalizedRotation(new org.joml.Quaternionf()), 1e-5F), "mirrored tilt kept");
    }

    @Test
    void pinnedBodyKeepsTheSeatedMagazine() {
        Matrix4f rest = new Matrix4f().translation(0.1F, 0.2F, -0.3F).rotateY(0.2F);
        Matrix4f gripRest = new Matrix4f(rest).translate(0, -0.08F, 0.12F);
        Matrix4f magRest = new Matrix4f(rest).translate(0.01F, -0.1F, 0.05F);
        Matrix4f move = new Matrix4f().translation(0.02F, 0.1F, 0).rotateX(-0.4F).rotateZ(0.3F);
        Matrix4f[] palette = {new Matrix4f(move).mul(rest), new Matrix4f(move).mul(gripRest),
                new Matrix4f(move).mul(magRest)};
        int[] parents = {-1, 0, 0};
        Matrix4f[] restInverse = GunPoser.restInverses(new Matrix4f[]{rest, gripRest, magRest}, parents);
        GunPoser.mirrorBody(palette, 0, restInverse, GunPoser.free(parents, 2), 1,
                gripRest.getTranslation(new Vector3f()), 1, new Matrix4f(), new Matrix4f(), new Vector3f());
        Matrix4f seat = new Matrix4f(palette[0]).invertAffine().mul(palette[2]);
        Matrix4f restSeat = new Matrix4f(rest).invertAffine().mul(magRest);
        assertTrue(seat.equals(restSeat, 1e-5F), seat + " != " + restSeat);
    }

    @Test
    void restSwapIsTheMirrorPose() {
        Matrix4f rest = rest();
        Matrix4f left = ShoulderSwap.pose(new Matrix4f(rest), rest, 1);
        Matrix4f expected = ShoulderSwap.mirrorX(new Matrix4f(rest));
        assertTrue(left.equals(expected, 1e-5F), left + " != " + expected);
    }
}
