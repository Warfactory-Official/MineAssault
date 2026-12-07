package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortPresentationTest {
    private static final float STEP = PortPresentation.STEP;
    /** Chamber of a hip-held rifle, view m; bore straight ahead. */
    private static final Vector3f PORT = new Vector3f(0.1F, -0.14F, -0.22F);
    private static final Vector3f AHEAD = new Vector3f(0, 0, -1);
    private static final Vector3f RIGHT = new Vector3f(1, 0, 0), LEFT = new Vector3f(-1, 0, 0);

    /** Breech shut, {@code open} m between samples {@code from} and {@code to} (ramped over 3), shut after. */
    private static float[] stroke(int n, int from, int to, float open) {
        float[] out = new float[n];
        for (int i = from; i <= to; i++) {
            out[i] = open * Math.min(1, Math.min(i - from + 1, to - i + 1) / 3F);
        }
        return out;
    }

    @Test
    void easesInBeforeTheStrokeAndOutAfterIt() {
        PortPresentation.Timeline t = PortPresentation.Timeline.of(stroke(60, 20, 30, 0.08F), STEP, false);
        assertEquals(0, t.weight(0), 1e-6F);
        assertTrue(t.weight(18 * STEP) > 0.5F, "mostly there before the bolt opens");
        assertEquals(1, t.weight(20 * STEP), 1e-3F);
        assertEquals(1, t.weight(30 * STEP), 1e-3F);
        assertEquals(0, t.weight(59 * STEP), 1e-3F);
        float last = 0, most = 0;
        for (float s = 0; s < 2; s += 1 / 60F) {
            most = Math.max(most, Math.abs(t.weight(s) - last));
            last = t.weight(s);
        }
        assertTrue(most < 0.15F, "no jump: " + most);
    }

    @Test
    void aBreechCaughtOpenPresentsOnlyItsRelease() {
        float[] open = new float[90];
        for (int i = 0; i < 70; i++) open[i] = 0.1F;
        open[70] = 0.05F;
        PortPresentation.Timeline t = PortPresentation.Timeline.of(open, STEP, false);
        assertEquals(0, t.weight(1), 1e-3F);
        assertEquals(1, t.weight(70 * STEP), 1e-3F);
    }

    @Test
    void strokesJoinWhileTheBreechStaysOpenBetweenThem() {
        float[] open = stroke(90, 10, 14, 0.08F);
        for (int i = 14; i <= 45; i++) open[i] = 0.08F;
        for (int i = 46; i <= 49; i++) open[i] = 0.08F - 0.02F * (i - 45);
        PortPresentation.Timeline t = PortPresentation.Timeline.of(open, STEP, false);
        assertEquals(2, t.spans().length);
        assertEquals(1, t.weight(30 * STEP), 1e-3F);
    }

    @Test
    void aJiggleOfTheBreechPresentsNothing() {
        assertTrue(PortPresentation.Timeline.of(stroke(40, 10, 20, 0.005F), STEP, false).empty());
        assertTrue(PortPresentation.Timeline.of(new float[40], STEP, true).empty());
    }

    @Test
    void aLoadStepOpenThroughoutHandsOverWithoutEasing() {
        float[] open = new float[30];
        java.util.Arrays.fill(open, 0.08F);
        PortPresentation.Timeline t = PortPresentation.Timeline.of(open, STEP, true);
        assertEquals(1, t.weight(0), 1e-6F);
        assertEquals(1, t.weight(29 * STEP), 1e-6F);
    }

    @Test
    void firingAndIdleActionsNeverPresent() {
        for (GunAction a : new GunAction[]{GunAction.FIRE, GunAction.FIRE_LAST, GunAction.FIRE_ADS,
                GunAction.FIRE_LAST_ADS, GunAction.IDLE, GunAction.AIM, GunAction.DRAW, GunAction.SPRINT}) {
            assertFalse(PortPresentation.presents(a), a.key());
        }
        assertTrue(PortPresentation.presents(GunAction.CHARGE));
        assertTrue(PortPresentation.presents(GunAction.CYCLE));
    }

    private static PortPresentation.Offset solve(Vector3fc port, Vector3fc normal, float face) {
        return PortPresentation.solve(port, normal, AHEAD, face, 1, PortPresentation.MAX_ROLL,
                PortPresentation.MAX_TIP, new PortPresentation.Offset());
    }

    /** deg between the port's normal and the eye, after {@code o}. */
    private static double off(Vector3fc port, Vector3fc normal, PortPresentation.Offset o) {
        Vector3f n = o.rotation(1, new Quaternionf()).transform(new Vector3f(normal));
        return Math.toDegrees(n.angle(new Vector3f(port).add(o.shift).negate()));
    }

    @Test
    void aSidePortTurnsTowardTheEyeWithinTheLimits() {
        for (Vector3f side : new Vector3f[]{RIGHT, LEFT, new Vector3f(0, -1, 0)}) {
            Vector3f port = side == LEFT ? new Vector3f(-0.1F, -0.14F, -0.22F) : PORT;
            PortPresentation.Offset o = solve(port, side, PortPresentation.FACE);
            assertFalse(o.none());
            assertTrue(off(port, side, o) < off(port, side, new PortPresentation.Offset()) - 15, side.toString());
            assertTrue(Math.toDegrees(o.turn.length()) <= PortPresentation.MAX_ROLL + PortPresentation.MAX_TIP + 0.1);
            assertTrue(Math.abs(o.shift.x) <= PortPresentation.MOVE_X + 1e-6F);
            assertTrue(Math.abs(o.shift.y) <= PortPresentation.MOVE_Y + 1e-6F);
            assertTrue(Math.abs(o.shift.z) <= PortPresentation.MOVE_Z + 1e-6F);
        }
        // right and left ports cant opposite ways
        assertTrue(solve(PORT, RIGHT, PortPresentation.FACE).turn.z > 0);
        assertTrue(solve(new Vector3f(-0.1F, -0.14F, -0.22F), LEFT, PortPresentation.FACE).turn.z < 0);
    }

    @Test
    void aPortFacingTheEyeIsLeftAlone() {
        // low and to the right of the eye: a port up and to the left looks back at it
        Vector3f port = new Vector3f(0.1F, -0.12F, -0.35F);
        assertTrue(solve(port, new Vector3f(-0.64F, 0.77F, 0), PortPresentation.FACE).none());
        // a slide's top port, seen from above at the pistol hold
        assertTrue(solve(new Vector3f(0.18F, -0.13F, -0.37F), new Vector3f(0, 1, 0),
                PortPresentation.FACE_OVER_TOP).none());
    }

    @Test
    void offsetTurnsAboutThePortAndMirrorsForTheLeftShoulder() {
        PortPresentation.Offset o = solve(PORT, RIGHT, PortPresentation.FACE);
        Vector3f port = new Vector3f(0.3F, -0.2F, 0.5F);
        Matrix4f gun = new Matrix4f().translation(PORT).scale(0.2F).translate(-port.x, -port.y, -port.z);
        Matrix4f moved = o.apply(new Matrix4f(gun), port, 1);
        assertEquals(0, moved.transformPosition(port, new Vector3f()).distance(new Vector3f(PORT).add(o.shift)), 1e-5F);
        Vector3f mirrored = new Vector3f(-PORT.x, PORT.y, PORT.z);
        Matrix4f left = o.apply(new Matrix4f().translation(mirrored), new Vector3f(), -1);
        Vector3f tip = moved.transformPosition(new Vector3f(port).add(0.5F, 0.5F, -1)).sub(new Vector3f(PORT).add(o.shift));
        Vector3f mirrorTip = left.transformPosition(new Vector3f(-0.1F, 0.1F, -0.2F))
                .sub(new Vector3f(-PORT.x - o.shift.x, PORT.y + o.shift.y, PORT.z + o.shift.z));
        assertEquals(-tip.x, mirrorTip.x, 1e-5F);
        assertEquals(tip.y, mirrorTip.y, 1e-5F);
        assertEquals(tip.z, mirrorTip.z, 1e-5F);
    }

    @Test
    void anArmAcrossTheLineOfSightCovers() {
        Vector3f point = new Vector3f(0, 0, -0.4F);
        assertTrue(PortPresentation.hides(point, new Vector3f(-0.2F, 0, -0.2F), new Vector3f(0.2F, 0, -0.2F), 0.05F,
                0.05F));
        assertFalse(PortPresentation.hides(point, new Vector3f(-0.2F, 0.1F, -0.2F), new Vector3f(0.2F, 0.1F, -0.2F),
                0.05F, 0.05F));
        // behind the round
        assertFalse(PortPresentation.hides(point, new Vector3f(-0.2F, 0, -0.5F), new Vector3f(0.2F, 0, -0.5F), 0.05F,
                0.05F));
        // the drawn arm is thick: 5 cm off the line still hides
        assertTrue(PortPresentation.hides(point, new Vector3f(-0.2F, 0.05F, -0.2F), new Vector3f(0.2F, 0.05F, -0.2F),
                PortPresentation.ELBOW_R, PortPresentation.FIST_R));
    }

    private static final PortPresentation.Stance STANCE = new PortPresentation.Stance(
            new Vector3f[]{new Vector3f(0.16F, -0.2F, 0.3F), new Vector3f(-0.18F, -0.2F, 0.1F)}, 0, null, 1.245F, 0.7F);

    private static PortPresentation.Hand hand(Vector3f wrist) {
        return wrist == null ? null : new PortPresentation.Hand(wrist, null, null, false);
    }

    /** Plan of a right-hand port whose model space is view space, its two hands held at the wrists (null: none). */
    private static PortPresentation.Plan plan(Vector3f right, Vector3f left, java.util.List<PortPresentation.Box> body) {
        Vector3f[] round = {new Vector3f(PORT), new Vector3f(PORT).add(0, 0, -0.03F)};
        Vector3f[] receiver = {new Vector3f(PORT).add(0, 0, 0.08F), new Vector3f(PORT).add(0, 0, -0.08F)};
        PortPresentation.Look look = new PortPresentation.Look(1, true, new Matrix4f(), PORT,
                new PortPresentation.Hand[]{hand(right), hand(left)}, round, receiver);
        return new PortPresentation.Plan(PORT, RIGHT, AHEAD, PortPresentation.FACE, new PortPresentation.Look[]{look},
                body, PortPresentation.Timeline.of(stroke(30, 10, 20, 0.08F), STEP, false));
    }

    private static PortPresentation.Offset chosen(PortPresentation.Plan plan) {
        return plan.solve(new Matrix4f(), STANCE, new PortPresentation.Offset());
    }

    @Test
    void aFreePortIsPresented() {
        PortPresentation.Offset o = chosen(plan(null, null, java.util.List.of()));
        assertFalse(o.none());
        assertTrue(off(PORT, RIGHT, o) < off(PORT, RIGHT, new PortPresentation.Offset()) - 15);
    }

    @Test
    void noPartOfTheGunIsBroughtUpToTheEye() {
        PortPresentation.Offset free = chosen(plan(null, null, java.util.List.of()));
        // a part of the gun the unguarded offset would put 3 cm in front of the eye
        Vector3f part = free.apply(new Matrix4f(), PORT, 1).invertAffine()
                .transformPosition(new Vector3f(0, -0.015F, -0.026F));
        PortPresentation.Plan plan = plan(null, null, java.util.List.of(new PortPresentation.Box(new Matrix4f(), part,
                part)));
        float floor = Math.min(plan.near(new Matrix4f(), new PortPresentation.Offset()), PortPresentation.NEAR_M);
        assertTrue(plan.near(new Matrix4f(), free) < floor, "the unguarded offset would");
        assertTrue(plan.near(new Matrix4f(), chosen(plan)) >= floor - 2e-3F);
    }

    @Test
    void aHandOnThePortLeavesTheGunWhereItIs() {
        assertTrue(chosen(plan(new Vector3f(PORT), null, java.util.List.of())).none());
    }

    /** Wrists all round the gun: whatever is chosen, no arm covers more of anything than without it. */
    @Test
    void noChosenMoveLeavesTheViewWorse() {
        int moved = 0, refused = 0;
        for (float x = -0.15F; x <= 0.2F; x += 0.07F) {
            for (float y = -0.3F; y <= -0.05F; y += 0.08F) {
                for (float z = -0.45F; z <= -0.15F; z += 0.1F) {
                    PortPresentation.Plan plan = plan(new Vector3f(PORT.x, -0.3F, -0.15F), new Vector3f(x, y, z),
                            java.util.List.of());
                    PortPresentation.Offset o = chosen(plan);
                    if (o.none()) {
                        refused++;
                        continue;
                    }
                    moved++;
                    PortPresentation.Look look = plan.looks()[0];
                    PortPresentation.Seen before = plan.see(new Matrix4f(), STANCE, look, new PortPresentation.Offset());
                    PortPresentation.Seen after = plan.see(new Matrix4f(), STANCE, look, o);
                    String at = x + " " + y + " " + z + " " + before + " -> " + after;
                    assertTrue(after.arms() <= before.arms() + PortPresentation.MORE_ARMS, at);
                    assertTrue(after.armsCentre() <= before.armsCentre() + PortPresentation.MORE_ARMS_CENTRE, at);
                    assertTrue(after.receiver() <= before.receiver() + PortPresentation.MORE_HIDDEN, at);
                    assertTrue(after.near() >= Math.min(before.near(), PortPresentation.ARM_NEAR_M) - 0.01F, at);
                }
            }
        }
        assertTrue(moved > 0 && refused > 0, moved + " moved, " + refused + " refused");
    }

    @Test
    void anArmThatWouldCrossTheScreenIsRefused() {
        // the support arm out to the left: moving the gun up and in brings it across the middle of the view
        PortPresentation.Plan plan = plan(null, new Vector3f(0.02F, -0.19F, -0.3F), java.util.List.of());
        PortPresentation.Offset full = solve(PORT, RIGHT, PortPresentation.FACE);
        PortPresentation.Look look = plan.looks()[0];
        PortPresentation.Seen before = plan.see(new Matrix4f(), STANCE, look, new PortPresentation.Offset());
        assertTrue(plan.see(new Matrix4f(), STANCE, look, full).worse(before), "the full move would");
        PortPresentation.Offset o = chosen(plan);
        assertFalse(plan.see(new Matrix4f(), STANCE, look, o).worse(before));
        assertTrue(o.shift.length() < full.shift.length(), "reduced");
    }

    @Test
    void onlyAnInternalFeedPresentsItsLoadsOpenBreech() {
        assertTrue(PortPresentation.whileOpen(GunAction.LOAD_LOOP, true));
        assertFalse(PortPresentation.whileOpen(GunAction.LOAD_START, false), "a magazine going in");
        assertFalse(PortPresentation.whileOpen(GunAction.CHARGE, true));
    }

    @Test
    void sightsSprintAndADeployedBipodHoldTheGun() {
        assertEquals(1, PortPresentation.hold(0, 0, 0), 0);
        assertEquals(0, PortPresentation.hold(1, 0, 0), 0);
        assertEquals(0, PortPresentation.hold(0, 1, 0), 0);
        assertEquals(0, PortPresentation.hold(0, 0, 1), 0);
        assertEquals(0.5F, PortPresentation.hold(0, 0, 0.5F), 1e-6F);
    }

    @Test
    void followerEasesToTheTargetWithoutOvershootAndRestartsForAnotherGun() {
        PortPresentation.Follow f = new PortPresentation.Follow();
        PortPresentation.Offset target = new PortPresentation.Offset();
        target.turn.set(0, 0, 0.5F);
        target.shift.set(-0.1F, 0, 0);
        Object gun = new Object();
        f.step(gun, 1, 0, target, false);
        assertEquals(0, f.shown.turn.z, 1e-6F);
        float last = 0, most = 0;
        for (int i = 1; i <= 60; i++) {
            float z = f.step(gun, 1, i / 60F, target, false).turn.z;
            assertTrue(z >= last - 1e-6F && z <= 0.5F + 1e-6F);
            most = Math.max(most, z - last);
            last = z;
        }
        assertEquals(0.5F, last, 1e-3F);
        assertTrue(most < 0.09F, "eased: " + most);
        // cancelled action: back out, still eased
        assertTrue(f.step(gun, 1, 61 / 60F, new PortPresentation.Offset(), false).turn.z > 0.4F);
        for (int i = 62; i < 71; i++) f.step(gun, 1, i / 60F, new PortPresentation.Offset(), true);
        assertTrue(f.shown.turn.z < 0.05F, "out of a shot's way in 0.15 s: " + f.shown.turn.z);
        f.step(gun, 1, 2, target, false);
        assertTrue(f.step(new Object(), 1, 2.01F, target, false).none());
    }
}
