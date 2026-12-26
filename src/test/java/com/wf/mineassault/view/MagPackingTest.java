package com.wf.mineassault.view;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.ammo.api.CaseMaterial;
import com.wf.wflib.ammo.api.Casing;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class MagPackingTest {
    private static final PlayerArms.Lengths ARMS = new PlayerArms.Lengths(0.26F, 0.33F);
    /** {@code player_arms.glb} fist, half sizes, m. */
    private static final float FIST_X = 0.0425F, FIST_Z = 0.045F;
    private static final int STEPS = 100;
    private static final float ROUND_S = 0.35F;

    private static final List<Calibre> CALIBRES = List.of(calibre(29.7F, 9, 10, CalibreKind.PISTOL),
            calibre(57.4F, 5.7F, 9.6F, CalibreKind.RIFLE), calibre(77, 7.9F, 12.4F, CalibreKind.RIFLE),
            calibre(138, 13, 20.4F, CalibreKind.RIFLE));

    private static Calibre calibre(float overall, float bullet, float body, CalibreKind kind) {
        return new Calibre(MineAssault.id("test"), "test", kind, bullet, overall * 0.7F, body, bullet, body, overall, overall * 0.4F,
                CaseMaterial.BRASS, Casing.RIFLE, 0.01F, 64);
    }

    private static List<MagPacking> packings(Calibre c, boolean mirrored) {
        BeltPacking belt = new BeltPacking(c, c.caseMm() * 1.35e-3F, c.overallMm() * 0.5e-3F);
        belt.depth(0);
        belt.side = mirrored ? -1 : 1;
        return List.of(new MagPacking(c), belt);
    }

    @Test
    void heldRoundTouchesTheFist() {
        for (Calibre c : CALIBRES) {
            for (boolean mirrored : new boolean[]{false, true}) {
                for (MagPacking p : packings(c, mirrored)) {
                    PackingPose pose = new PackingPose();
                    PackingSway sway = new PackingSway();
                    pose.mouth(p instanceof BeltPacking, false, mirrored, 1, 0, sway);
                    for (int i = 0; i <= 12 * STEPS; i++) {
                        p.stroke(i / STEPS, i % STEPS / (float) STEPS);
                        sway.step(ROUND_S / STEPS, p.push, p.meet, p.out);
                        pose.mouth(p instanceof BeltPacking, false, mirrored, 1, 0, sway);
                        if (!p.held || !p.gripped) continue;
                        float gap = gap(p, pose, mirrored);
                        assertTrue(gap <= 0, c.overallMm() + " mm " + p.getClass().getSimpleName() + " mirrored " + mirrored
                                + " at " + i + ": " + gap * 1000 + " mm");
                    }
                }
            }
        }
    }

    @Test
    void heldMagazineStaysInTheFist() {
        for (boolean mirrored : new boolean[]{false, true}) {
            for (float depth : new float[]{0.05F, 0.12F, 0.22F}) {
                MagPacking p = new MagPacking(CALIBRES.get(1));
                PackingPose pose = new PackingPose();
                PackingSway sway = new PackingSway();
                Vector3f shoulder = new Vector3f(), wrist = new Vector3f(), elbow = new Vector3f();
                Matrix4f lower = new Matrix4f(), rest = null;
                float travel = 0;
                Vector3f from = null;
                for (int i = 0; i <= 12 * STEPS; i++) {
                    p.stroke(i / STEPS, i % STEPS / (float) STEPS);
                    sway.step(ROUND_S / STEPS, p.push, p.meet, p.out);
                    pose.mouth(false, false, mirrored, 1, 0, sway);
                    pose.hold(0, depth, false, false, mirrored, ARMS, shoulder, wrist);
                    ArmViewPose.solve(wrist, null, shoulder, pose.pole(!mirrored, mirrored), ARMS, new Matrix4f(), lower, elbow);
                    Matrix4f inFist = lower.invertAffine(new Matrix4f()).mul(pose.mouth);
                    if (rest == null) {
                        rest = inFist;
                        from = pose.mouth.getTranslation(new Vector3f());
                    }
                    assertTrue(inFist.equals(rest, 1e-4F), "slips, mirrored " + mirrored + " depth " + depth + " at " + i);
                    travel = Math.max(travel, from.distance(pose.mouth.getTranslation(new Vector3f())));
                }
                assertTrue(travel > 0.005F && travel < 0.05F, "magazine travel " + travel);
            }
        }
    }

    @Test
    void strokeHasNoJump() {
        for (Calibre c : CALIBRES) {
            for (MagPacking p : packings(c, false)) {
                float most = (p.length > MagPacking.FIST ? 0.060F : 0.012F);
                p.stroke(0, 0);
                Vector3f hand = new Vector3f(p.hand), step = new Vector3f(), last = new Vector3f();
                for (int i = 1; i <= 12 * STEPS; i++) {
                    p.stroke(i / STEPS, i % STEPS / (float) STEPS);
                    p.hand.sub(hand, step);
                    float at = i % STEPS / (float) STEPS;
                    // seating is a stop
                    if (i > 1 && Math.abs(at - MagPacking.HOME) > 0.021F) {
                        assertTrue(step.distance(last) < most / 6, c.overallMm() + " mm jerk at " + i + ": " + step.distance(last));
                    }
                    last.set(step);
                    assertTrue(hand.distance(p.hand) < most, c.overallMm() + " mm at " + i + ": " + hand.distance(p.hand));
                    hand.set(p.hand);
                }
            }
        }
    }

    private static float gap(MagPacking p, PackingPose pose, boolean mirrored) {
        Vector3f shoulder = new Vector3f(), wrist = new Vector3f();
        Quaternionf hand = pose.fit(p, mirrored, ARMS, shoulder, wrist);
        Matrix4f lower = new Matrix4f();
        float twist = ArmViewPose.solve(wrist, hand, shoulder, pose.pole(mirrored, mirrored), ARMS,
                new Matrix4f(), lower, new Vector3f());
        Matrix4f toFist = lower.rotateY(twist).invert();
        float best = Float.MAX_VALUE;
        for (int k = 0; k <= 10; k++) {
            Vector3f q = toFist.transformPosition(pose.mouth.transformPosition(new Vector3f(0, 0, -p.length * k / 10).rotateX(p.tilt).add(p.base)));
            float x = Math.max(0, Math.abs(q.x) - FIST_X), z = Math.max(0, Math.abs(q.z) - FIST_Z);
            float y = Math.max(0, Math.max(-q.y, q.y - ARMS.forearm()));
            best = Math.min(best, (float) Math.sqrt(x * x + y * y + z * z));
        }
        return best - p.radius;
    }
}
