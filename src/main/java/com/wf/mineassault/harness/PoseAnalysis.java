package com.wf.mineassault.harness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pose trace analysis (no Minecraft types, unit-tested): per drawn player frame, the axes of the rig's leg / torso
 * joints in the entity-local frame (body yaw removed), flagged for the three things that look wrong on screen: a leg
 * splayed sideways ({@link #SPLAY_DEG}) or turned off the body's heading ({@link #TWIST_DEG}) in an upright posture,
 * and a joint or the body yaw jumping faster than a body can move ({@link #SNAP_DEG_PER_TICK},
 * {@link #YAW_SNAP_DEG_PER_TICK}). Live and replay frames are counted apart so the two can be compared.
 */
public final class PoseAnalysis {
    /** Joints sampled per frame, in {@link Sample#axes} order. */
    public static final String[] JOINTS = {"torso", "leftLeg", "leftShin", "rightLeg", "rightShin",
            "head", "leftArm", "leftForearm", "rightArm", "rightForearm"};
    /** The leg checks (splay, twist) cover {@code JOINTS[1..LEG_END)}; the arms and head are only traced and snap-checked. */
    static final int LEG_END = 5;
    /** Floats per joint: the joint's +y axis, then its +z axis, entity-local. */
    public static final int PER_JOINT = 6;
    public static final int FLAG_REPLAY = 1;
    public static final int FLAG_EXPORTING = 2;
    public static final int FLAG_SKIPPING = 4;
    public static final int FLAG_LOCAL = 8;

    /** Leg sideways lean from vertical, upright postures. A stride is sagittal; a step out is well under this. */
    static final double SPLAY_DEG = 35;
    /** Leg heading off the entity's body yaw, upright postures. */
    static final double TWIST_DEG = 30;
    /** Walking swings a leg about 20 deg/tick at most. */
    static final double SNAP_DEG_PER_TICK = 100;
    static final double YAW_SNAP_DEG_PER_TICK = 60;
    /** Pairs further apart than this are a seek or a lag spike, not motion. */
    static final double MAX_DT_TICKS = 3;
    private static final int MAX_EXAMPLES = 6;

    private PoseAnalysis() {
    }

    /** {@code t}: game ticks + partial; {@code posture}: AHF effective posture name; {@code axes}: joint axes. */
    public record Sample(String player, double t, int flags, String posture, double bodyYaw, float[] axes,
                         double[] state) {
        /** {@link #state}: look yaw, head yaw, AHF body yaw, lean, height, side, walk speed, walk pos, vanilla pose, requested posture,
         * level, side target, stamp - game time, entity speed b/t, suspended, flying, spectator,
         * isLocalPlayer, passenger, identity of the drawn model (two models of one player = two draws per frame),
         * head joint origin: model space xyz, camera-relative xyz. */
        public static final int STATE = 26;

        public Sample(String player, double t, int flags, String posture, double bodyYaw, float[] axes) {
            this(player, t, flags, posture, bodyYaw, axes, new double[STATE]);
        }

        boolean replay() {
            return (flags & FLAG_REPLAY) != 0;
        }

        boolean lying() {
            return posture.equals("PRONE") || posture.equals("DOWNED");
        }
    }

    public record Finding(String kind, String player, double t, String posture, boolean replay, String joint,
                          double value) {
    }

    public record Report(int live, int replay, int rewinds, List<Finding> findings) {
        public long count(String kind, boolean replay) {
            return findings.stream().filter(f -> f.kind.equals(kind) && f.replay == replay).count();
        }

        /** Per kind and mode: count, worst value, first examples. */
        public String format() {
            StringBuilder b = new StringBuilder();
            b.append(String.format(Locale.ROOT, "frames live=%d replay=%d rewinds=%d%n", live, replay, rewinds));
            Map<String, List<Finding>> by = new HashMap<>();
            for (Finding f : findings) {
                by.computeIfAbsent(f.kind + (f.replay ? " [replay]" : " [live]"), k -> new ArrayList<>()).add(f);
            }
            if (by.isEmpty()) {
                return b.append("no findings\n").toString();
            }
            by.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                List<Finding> l = e.getValue();
                double worst = l.stream().mapToDouble(f -> Math.abs(f.value)).max().orElse(0);
                b.append(String.format(Locale.ROOT, "%s: %d, worst %.1f%n", e.getKey(), l.size(), worst));
                for (int i = 0; i < Math.min(MAX_EXAMPLES, l.size()); i++) {
                    Finding f = l.get(i);
                    b.append(String.format(Locale.ROOT, "  t=%.2f %s %s %s %.1f%n", f.t, f.player, f.posture, f.joint,
                            f.value));
                }
            });
            return b.toString();
        }
    }

    public static Report analyze(List<Sample> samples) {
        List<Finding> out = new ArrayList<>();
        int live = 0;
        int replay = 0;
        int rewinds = 0;
        double flip = headingFlip(samples);
        Map<String, Sample> last = new HashMap<>();
        for (Sample s : samples) {
            if (s.replay()) {
                replay++;
            } else {
                live++;
            }
            if (!s.lying()) {
                for (int j = 1; j < LEG_END; j++) {
                    double splay = lateral(s.axes, j);
                    if (Math.abs(splay) > SPLAY_DEG) {
                        out.add(find("leg_splay", s, JOINTS[j], splay));
                    }
                    double twist = twist(s.axes, j, flip);
                    if (headingDefined(s.axes, j) && Math.abs(twist) > TWIST_DEG) {
                        out.add(find("leg_twist", s, JOINTS[j], twist));
                    }
                }
            }
            Sample p = last.put(s.player, s);
            if (p == null) {
                continue;
            }
            double dt = s.t - p.t;
            if (dt < 0) {
                rewinds++;
                continue;
            }
            if (dt < 1e-3 || dt > MAX_DT_TICKS) {
                continue;
            }
            for (int j = 0; j < JOINTS.length; j++) {
                double rate = angle(p.axes, s.axes, j) / dt;
                if (rate > SNAP_DEG_PER_TICK) {
                    out.add(find("joint_snap", s, JOINTS[j], rate));
                }
            }
            double yaw = Math.abs(wrap(s.bodyYaw - p.bodyYaw)) / dt;
            if (yaw > YAW_SNAP_DEG_PER_TICK) {
                out.add(find("yaw_snap", s, "body", yaw));
            }
        }
        return new Report(live, replay, rewinds, out);
    }

    private static Finding find(String kind, Sample s, String joint, double v) {
        return new Finding(kind, s.player, s.t, s.posture, s.replay(), joint, v);
    }

    /** Axis sign and handedness depend on the renderer's flip; fold a median heading near 180 back to 0. */
    private static double headingFlip(List<Sample> samples) {
        List<Double> h = new ArrayList<>();
        for (Sample s : samples) {
            if (!s.lying() && headingDefined(s.axes, 1)) {
                h.add(rawHeading(s.axes, 1));
            }
        }
        if (h.isEmpty()) {
            return 0;
        }
        h.sort(Double::compare);
        return Math.abs(h.get(h.size() / 2)) > 90 ? 180 : 0;
    }

    /**
     * How far the joint's axis leaves the entity's forward-vertical plane, toward local x, deg. A stance sets the
     * thigh and shin forward or back (a half-kneel has the thigh level and the shin flat); only sideways is a splay.
     */
    static double lateral(float[] a, int joint) {
        return Math.toDegrees(Math.asin(Math.clamp(a[joint * PER_JOINT], -1, 1)));
    }

    /** Heading is only defined while the joint's +z axis lies flat (a kneeling thigh's points up or down). */
    private static boolean headingDefined(float[] a, int joint) {
        return Math.abs(a[joint * PER_JOINT + 4]) < 0.5;
    }

    private static double rawHeading(float[] a, int joint) {
        int o = joint * PER_JOINT + 3;
        return Math.toDegrees(Math.atan2(a[o], a[o + 2]));
    }

    static double twist(float[] a, int joint, double flip) {
        return wrap(rawHeading(a, joint) - flip);
    }

    /** Angle between a joint's +y axes in two samples, deg. */
    static double angle(float[] a, float[] b, int joint) {
        int o = joint * PER_JOINT;
        double dot = a[o] * b[o] + a[o + 1] * b[o + 1] + a[o + 2] * b[o + 2];
        return Math.toDegrees(Math.acos(Math.clamp(dot, -1, 1)));
    }

    static double wrap(double deg) {
        double d = deg % 360;
        return d > 180 ? d - 360 : d < -180 ? d + 360 : d;
    }
}
