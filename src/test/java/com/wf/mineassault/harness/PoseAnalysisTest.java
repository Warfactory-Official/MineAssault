package com.wf.mineassault.harness;

import com.wf.mineassault.harness.PoseAnalysis.Sample;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoseAnalysisTest {
    private static final int LEFT_LEG = 1;
    private static final int RIGHT_LEG = 3;

    /** Every joint hanging straight down, facing front: the rest pose. */
    private static float[] rest() {
        float[] a = new float[PoseAnalysis.JOINTS.length * PoseAnalysis.PER_JOINT];
        for (int j = 0; j < PoseAnalysis.JOINTS.length; j++) {
            a[j * 6 + 1] = -1;
            a[j * 6 + 5] = 1;
        }
        return a;
    }

    /** Leg {@code j} swung {@code deg} about entity-local z (sideways) or x (stride), heading turned {@code turn}. */
    private static float[] leg(int j, double sideDeg, double strideDeg, double turnDeg) {
        float[] a = rest();
        double s = Math.toRadians(sideDeg);
        double f = Math.toRadians(strideDeg);
        a[j * 6] = (float) Math.sin(s);
        a[j * 6 + 1] = (float) -Math.cos(s) * (float) Math.cos(f);
        a[j * 6 + 2] = (float) Math.sin(f);
        double t = Math.toRadians(turnDeg);
        a[j * 6 + 3] = (float) Math.sin(t);
        a[j * 6 + 5] = (float) Math.cos(t);
        return a;
    }

    private static Sample at(double t, int flags, String posture, double yaw, float[] axes) {
        return new Sample("Steve", t, flags, posture, yaw, axes);
    }

    @Test
    void aWalkingStrideIsClean() {
        List<Sample> s = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            double swing = 35 * Math.sin(i * 0.3);
            s.add(at(i * 0.5, 0, "STAND", 10, leg(LEFT_LEG, 0, swing, 0)));
        }
        assertTrue(PoseAnalysis.analyze(s).findings().isEmpty(), PoseAnalysis.analyze(s).format());
    }

    /** Half-kneel: left thigh level forward, shin down; right thigh forward-down, shin flat back. */
    @Test
    void aHalfKneelIsNotASplayOrATwist() {
        float[] a = rest();
        a[LEFT_LEG * 6 + 1] = 0;
        a[LEFT_LEG * 6 + 2] = 1;
        a[LEFT_LEG * 6 + 3] = 0;
        a[LEFT_LEG * 6 + 4] = -1;
        a[LEFT_LEG * 6 + 5] = 0;
        a[RIGHT_LEG * 6 + 1] = 0;
        a[RIGHT_LEG * 6 + 2] = -1;
        a[RIGHT_LEG * 6 + 3] = 0;
        a[RIGHT_LEG * 6 + 4] = 1;
        a[RIGHT_LEG * 6 + 5] = 0;
        assertTrue(PoseAnalysis.analyze(List.of(at(0, 0, "KNEEL", 0, a))).findings().isEmpty());
    }

    @Test
    void aSplayedLegIsFlaggedUprightButNotProne() {
        List<Sample> up = List.of(at(0, 0, "STAND", 0, leg(RIGHT_LEG, 50, 0, 0)));
        assertEquals(1, PoseAnalysis.analyze(up).count("leg_splay", false));
        List<Sample> prone = List.of(at(0, 0, "PRONE", 0, leg(RIGHT_LEG, 50, 0, 0)));
        assertTrue(PoseAnalysis.analyze(prone).findings().isEmpty());
    }

    @Test
    void aBootTurnedOffTheBodyIsATwist() {
        List<Sample> s = List.of(at(0, PoseAnalysis.FLAG_REPLAY, "KNEEL", 0, leg(LEFT_LEG, 0, 0, 60)));
        PoseAnalysis.Report r = PoseAnalysis.analyze(s);
        assertEquals(1, r.count("leg_twist", true));
        assertEquals(0, r.count("leg_twist", false));
    }

    @Test
    void aMirroredFrameConventionIsFoldedBack() {
        float[] a = rest();
        for (int j = 0; j < PoseAnalysis.JOINTS.length; j++) {
            a[j * 6 + 5] = -1;
        }
        assertTrue(PoseAnalysis.analyze(List.of(at(0, 0, "STAND", 0, a))).findings().isEmpty());
    }

    @Test
    void aJumpInOneFrameIsASnapButASeekIsNot() {
        List<Sample> snap = List.of(at(10.0, 0, "STAND", 0, leg(LEFT_LEG, 0, 0, 0)),
                at(10.2, 0, "STAND", 0, leg(LEFT_LEG, 0, 80, 0)));
        assertEquals(1, PoseAnalysis.analyze(snap).count("joint_snap", false));
        List<Sample> seek = List.of(at(10.0, 0, "STAND", 0, leg(LEFT_LEG, 0, 0, 0)),
                at(200.0, 0, "STAND", 0, leg(LEFT_LEG, 0, 80, 0)));
        assertTrue(PoseAnalysis.analyze(seek).findings().isEmpty());
    }

    @Test
    void aBodyYawSnapAndARewindAreCounted() {
        List<Sample> s = List.of(at(10.0, 0, "STAND", 0, rest()), at(10.5, 0, "STAND", 120, rest()),
                at(4.0, 0, "STAND", 120, rest()));
        PoseAnalysis.Report r = PoseAnalysis.analyze(s);
        assertEquals(1, r.count("yaw_snap", false));
        assertEquals(1, r.rewinds());
    }

    @Test
    void yawWrapsAroundTheSeam() {
        List<Sample> s = List.of(at(10.0, 0, "STAND", 175, rest()), at(11.0, 0, "STAND", -175, rest()));
        assertTrue(PoseAnalysis.analyze(s).findings().isEmpty());
    }

    @Test
    void liveAndReplayAreCountedApart() {
        List<Sample> s = List.of(at(0, 0, "STAND", 0, leg(LEFT_LEG, 60, 0, 0)),
                at(0, PoseAnalysis.FLAG_REPLAY, "STAND", 0, leg(LEFT_LEG, 60, 0, 0)));
        PoseAnalysis.Report r = PoseAnalysis.analyze(s);
        assertEquals(1, r.live());
        assertEquals(1, r.replay());
        assertEquals(1, r.count("leg_splay", true));
        assertEquals(1, r.count("leg_splay", false));
        assertTrue(r.format().contains("leg_splay [replay]"));
    }

    /** The arms and head are traced and snap-checked like the legs, but never judged by the leg splay/twist rules. */
    @Test
    void anArmSnapIsCountedAndAnArmOutIsNotALegSplay() {
        int rightArm = Arrays.asList(PoseAnalysis.JOINTS).indexOf("rightArm");
        List<Sample> s = new ArrayList<>();
        float[] out = rest();
        out[rightArm * 6] = 1;      // arm straight out to the side: fine for an arm
        out[rightArm * 6 + 1] = 0;
        s.add(at(0, 0, "STAND", 0, rest()));
        s.add(at(0.5, 0, "STAND", 0, out));
        PoseAnalysis.Report r = PoseAnalysis.analyze(s);
        assertEquals(1, r.count("joint_snap", false), r.format());
        assertEquals(0, r.count("leg_splay", false), r.format());
    }
}
