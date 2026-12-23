package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.wflib.view.api.ArmLimits;
import com.wf.wflib.view.api.ArmViewPose;
import com.wf.wflib.view.api.PlayerArms;
import org.jetbrains.annotations.Nullable;
import org.joml.Intersectionf;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;

/**
 * First-person port presentation: while a hand-worked action moves the breech, the drawn gun is brought up and canted so
 * its ejection port faces the eye. Port from the gun's own frames (CHAMBER_SEAT, EJECT off the bore), timing from the
 * action's clips ({@link Plan}), pose in view space ({@link #solve}), eased by {@link Follow}. Never worse than no
 * presentation: a move is drawn only if, in every sampled frame, arms and gun cover the screen and the receiver no more
 * than unmoved ({@link Seen#worse}). Drawn gun and arms only: shots, crosshair and action timing untouched. Pure.
 */
final class PortPresentation {
    /**
     * deg about the bore: a port turned within this of the eye's side faces it and is left alone, fully presented
     * {@link #FACE_BLEND} further. About the bore only: the eye sits behind every port, along it.
     */
    static final float FACE = 35, FACE_BLEND = 20;
    /** deg: {@link #FACE} of a slide's port, open over the top: seen from anywhere above it (pistols at the hip). */
    static final float FACE_OVER_TOP = 85;
    /** Where a presented port goes, view m; ahead of the eye by at least {@code -AHEAD}. */
    static final float MIN_X = -0.03F, MAX_X = 0.04F, MIN_Y = -0.11F, MAX_Y = -0.06F, AHEAD = -0.32F;
    /** m: largest move per axis (arms keep their reach). */
    static final float MOVE_X = 0.12F, MOVE_Y = 0.09F, MOVE_Z = 0.15F;
    /** deg: cant about the bore: stops this short of facing, at most {@link #MAX_ROLL}. */
    static final float ROLL_SLACK = 15, MAX_ROLL = 25;
    /** deg: then tipped toward the eye until this close to it, at most {@link #MAX_TIP}. */
    static final float TIP_TARGET = 30, MAX_TIP = 25;
    /** {@code {move share, cant, tip}} tried ({@link Plan#solve}), smallest first: a larger one must show more. */
    private static final float[][] TRIALS = {{0, 15, 0}, {0, MAX_ROLL, 0}, {0, 0, MAX_TIP}, {0, MAX_ROLL, MAX_TIP},
            {0.35F, MAX_ROLL, 0}, {0.35F, MAX_ROLL, MAX_TIP}, {0.65F, MAX_ROLL, 0}, {0.65F, 0, MAX_TIP},
            {0.65F, MAX_ROLL, MAX_TIP}, {1, MAX_ROLL, 0}, {1, 0, MAX_TIP}, {1, MAX_ROLL, MAX_TIP}};
    /** m ahead of the seat: points of the chambered round. */
    private static final float[] ROUND_M = {0.008F, 0.025F, 0.045F};
    /** m ahead of (behind) the seat, and out of the port: points of the receiver. */
    private static final float[] RECEIVER_M = {-0.12F, -0.06F, 0, 0.06F, 0.12F};
    private static final float RECEIVER_OUT_M = 0.015F;
    /** The drawn arm ({@code player_arms.glb}, {@code malib/arms.py} PROFILE, sleeve on): bones and radii, m. */
    static final PlayerArms.Lengths ARMS = new PlayerArms.Lengths(0.26F, 0.33F);
    static final float SHOULDER_R = 0.068F, ELBOW_R = 0.062F, FIST_R = 0.054F;
    /** Screen rays judged; the centre = this far out of the middle, share of the half screen. */
    private static final int RAYS_X = 24, RAYS_Y = 14;
    private static final float CENTRE = 0.45F;
    /** Frames of an action judged, at most. */
    private static final int LOOKS = 16;
    /** An arm moved nearer the eye than this (and nearer than it was) is rejected, m. */
    static final float ARM_NEAR_M = 0.16F;
    /** Most a move may add, share: arms on the screen / its centre; anything on them; receiver or round behind an arm. */
    static final float MORE_ARMS = 0.01F, MORE_ARMS_CENTRE = 0.02F, MORE_SCREEN = 0.03F, MORE_CENTRE = 0.08F,
            MORE_HIDDEN = 0.05F;
    /** Least gain in what shows ({@link Plan#shows}) worth moving for; a larger move must gain this much more. */
    static final float GAIN = 0.1F, BETTER = 0.04F;
    /** Forearm twist let go with the gun fully moved ({@link Offset#freeTwist}). */
    static final float FREE_TWIST = 0.5F;
    /** m: a presented gun comes no nearer the eye than this (or than it already was). */
    static final float NEAR_M = 0.08F;

    /** m: breech opening that counts as open; travel per sample that counts as moving; a stroke's least peak. */
    static final float MOVING = 0.002F, MIN_STROKE = 0.008F;
    /** s between clip samples. */
    static final float STEP = 1 / 30F;
    /** s: eased in this long before the stroke (never faster than {@link #MIN_RISE}), held after it, eased out. */
    static final float LEAD = 0.28F, MIN_RISE = 0.2F, TAIL = 0.2F, FALL = 0.35F;
    /** s: strokes this close are one; further while the breech stays open between them. */
    static final float JOIN = 0.35F, JOIN_OPEN = 1.5F;

    private PortPresentation() {
    }

    /** Hand-worked actions that may present. */
    static boolean presents(@Nullable GunAction a) {
        return a != null && switch (a) {
            case CYCLE, CHARGE, UNJAM, RELOAD_TACTICAL, RELOAD_EMPTY, RELOAD_QUICK, MAG_IN_TACTICAL, MAG_IN_EMPTY, UNLOAD,
                 INSPECT, INSPECT_EMPTY, INSPECT_UNLOADED, INSPECT_UNLOADED_EMPTY, MAG_CHECK, LOAD_START, LOAD_START_EMPTY,
                 LOAD_LOOP, LOAD_END -> true;
            default -> false;
        };
    }

    /** Share of the offset drawn at eased {@code ads} / {@code sprint} / {@code bipod} deployment: none rested. */
    static float hold(float ads, float sprint, float bipod) {
        return (1 - ads) * (1 - sprint) * (1 - bipod);
    }

    /**
     * Internal loads: rounds go in through the open port => presented while it is open, moving or not. A magazine gun's
     * load steps seat a magazine: strokes only, as the rest.
     */
    static boolean whileOpen(GunAction a, boolean internalFeed) {
        return internalFeed && (a == GunAction.LOAD_START || a == GunAction.LOAD_START_EMPTY || a == GunAction.LOAD_LOOP
                || a == GunAction.LOAD_END);
    }

    /** Spans of one action step, s, as {@code {from, to}} pairs, sorted. */
    record Timeline(float[] spans, float length) {
        /**
         * {@code open}: breech opening, m, every {@code step} s from the step's start. {@code whileOpen}: spans = open;
         * else only the strokes (a breech merely caught open shows nothing new).
         */
        static Timeline of(float[] open, float step, boolean whileOpen) {
            int n = open.length;
            List<float[]> spans = new ArrayList<>();
            for (int i = 0; i < n; ) {
                if (!active(open, i, whileOpen)) {
                    i++;
                    continue;
                }
                int from = i;
                float peak = 0;
                while (i < n && active(open, i, whileOpen)) {
                    peak = Math.max(peak, open[i++]);
                }
                if (peak < MIN_STROKE) continue;
                float[] last = spans.isEmpty() ? null : spans.getLast();
                float gap = last == null ? Float.POSITIVE_INFINITY : from * step - last[1];
                if (gap <= JOIN || gap <= JOIN_OPEN && openBetween(open, Math.round(last[1] / step), from)) {
                    last[1] = (i - 1) * step;
                } else {
                    spans.add(new float[]{from * step, (i - 1) * step});
                }
            }
            float[] out = new float[2 * spans.size()];
            for (int k = 0; k < spans.size(); k++) {
                out[2 * k] = spans.get(k)[0];
                out[2 * k + 1] = spans.get(k)[1];
            }
            Timeline t = new Timeline(out, (n - 1) * step);
            return whileOpen ? t.carried(step) : t;
        }

        /** A load step cut by its neighbour: open from its first / to its last sample => no ease there. */
        private Timeline carried(float step) {
            if (spans.length > 0) {
                if (spans[0] <= step / 2) spans[0] = Float.NEGATIVE_INFINITY;
                if (spans[spans.length - 1] >= length - step / 2) spans[spans.length - 1] = Float.POSITIVE_INFINITY;
            }
            return this;
        }

        private static boolean active(float[] open, int i, boolean whileOpen) {
            if (whileOpen) return open[i] > ChamberView.MIN_OPEN;
            float before = open[Math.max(i - 1, 0)], after = open[Math.min(i + 1, open.length - 1)];
            return Math.abs(after - before) > MOVING
                    && Math.max(open[i], Math.max(before, after)) > ChamberView.MIN_OPEN;
        }

        private static boolean openBetween(float[] open, int from, int to) {
            for (int i = from; i <= to; i++) {
                if (open[i] <= ChamberView.MIN_OPEN) return false;
            }
            return true;
        }

        boolean empty() {
            return spans.length == 0;
        }

        /** Presentation share {@code t} s into the step. */
        float weight(float t) {
            float w = 0;
            for (int k = 0; k < spans.length; k += 2) {
                float from = spans[k], to = spans[k + 1];
                float rise = 1;
                if (from != Float.NEGATIVE_INFINITY) {
                    float start = Math.max(from - LEAD, 0);
                    rise = smooth((t - start) / Math.max(from - start, MIN_RISE));
                }
                // out by the step's end where the stroke leaves room for it
                float hold = Math.max(to, Math.min(to + TAIL, length - FALL));
                w = Math.max(w, Math.min(rise, 1 - smooth((t - hold) / FALL)));
            }
            return w;
        }
    }

    /**
     * One arm's goals at a sampled frame, gun model space: the wrist, the hand frame (null unoriented), the elbow pole:
     * a direction, or with {@code hinted} a point; null => the arm's default.
     */
    record Hand(Vector3fc wrist, @Nullable Quaternionfc frame, @Nullable Vector3fc pole, boolean hinted) {
    }

    /** One clip sample: the gun's palette and its hands [right, left] (null: not on the gun). */
    record Posed(Matrix4f[] palette, Hand[] hands) {
    }

    /**
     * A judged frame of an action, gun model space: presentation share, the breech travels (the round shows), the body's
     * move off the reference pose, the seat, the hands, points of the round and of the receiver.
     */
    record Look(float weight, boolean stroke, Matrix4fc body, Vector3fc seat, Hand[] hands, Vector3fc[] round,
                Vector3fc[] receiver) {
    }

    /** The viewer: shoulders [right, left] view m, {@link ArmViewPose} reach and limits, half-FOV tangents. */
    record Stance(Vector3fc[] shoulders, float minReach, @Nullable ArmLimits limits, float tanX, float tanY) {
        Stance copy() {
            return new Stance(new Vector3fc[]{new Vector3f(shoulders[0]), new Vector3f(shoulders[1])}, minReach, limits,
                    tanX, tanY);
        }

        boolean same(Stance o) {
            return shoulders[0].equals(o.shoulders[0], 1e-4F) && shoulders[1].equals(o.shoulders[1], 1e-4F)
                    && minReach == o.minReach && limits == o.limits && tanX == o.tanX && tanY == o.tanY;
        }
    }

    /**
     * One frame as the eye gets it: screen shares behind the arms (whole, centre) and behind arms or gun, shares of the
     * receiver and round points behind an arm, m to the nearest arm.
     */
    record Seen(float arms, float armsCentre, float screen, float centre, float receiver, float round, float near) {
        boolean worse(Seen unmoved) {
            return arms > unmoved.arms + MORE_ARMS || armsCentre > unmoved.armsCentre + MORE_ARMS_CENTRE
                    || screen > unmoved.screen + MORE_SCREEN || centre > unmoved.centre + MORE_CENTRE
                    || receiver > unmoved.receiver + MORE_HIDDEN || round > unmoved.round + MORE_HIDDEN
                    || near < Math.min(unmoved.near, ARM_NEAR_M) - 0.01F;
        }
    }

    /** Last {@link Plan#solve}: the same viewer gets the same offset. */
    static final class Memo {
        private final Matrix4f view = new Matrix4f();
        private final Offset offset = new Offset();
        @Nullable
        private Stance stance;
    }

    /**
     * One action of one gun, gun model space: port centre, its outward normal, the bore (toward the muzzle);
     * {@code face}: deg off the eye the port may stay at; {@code looks}: judged frames; {@code body}: the gun's boxes.
     */
    record Plan(Vector3fc port, Vector3fc normal, Vector3fc forward, float face, Look[] looks, List<Box> body,
                Timeline timeline, Memo memo) {
        Plan(Vector3fc port, Vector3fc normal, Vector3fc forward, float face, Look[] looks, List<Box> body,
             Timeline timeline) {
            this(port, normal, forward, face, looks, body, timeline, new Memo());
        }

        /**
         * {@code overTop}: a slide's port => open upward (seat +Y), else toward the EJECT side of the bore.
         * {@code reference}: closed pose. {@code posed}: sample {@code i} ({@link #STEP} apart, {@code count} of them);
         * the port is averaged over the presented ones. Null => nothing to present (no side to the port, or the breech
         * is not worked).
         */
        @Nullable
        static Plan of(ChamberRig chamber, Matrix4f[] reference, int muzzle, int breech, int eject, float metres,
                       boolean overTop, List<Box> body, int count, boolean whileOpen, IntFunction<Posed> posed) {
            if (eject < 0) return null;
            Matrix4f toSeat = new Matrix4f(reference[chamber.seat]).invertAffine();
            Vector3f forward = toSeat.transformPosition(reference[muzzle].getTranslation(new Vector3f()))
                    .sub(toSeat.transformPosition(reference[breech].getTranslation(new Vector3f()))).normalize();
            Vector3f side = toSeat.transformPosition(reference[eject].getTranslation(new Vector3f()));
            side.fma(-side.dot(forward), forward);
            if (reference[chamber.seat].transformDirection(side, new Vector3f()).length() * metres < 1e-3F) return null;
            side.normalize();
            if (overTop) {
                Vector3f up = new Vector3f(0, 1, 0);
                side.set(up.fma(-up.dot(forward), forward).normalize());
            }
            float[] open = new float[count];
            Matrix4f[] seats = new Matrix4f[count];
            Hand[][] hands = new Hand[count][];
            for (int i = 0; i < count; i++) {
                Posed p = posed.apply(i);
                open[i] = chamber.open(p.palette());
                seats[i] = new Matrix4f(p.palette()[chamber.seat]);
                hands[i] = p.hands();
            }
            Timeline timeline = Timeline.of(open, STEP, whileOpen);
            if (timeline.empty()) return null;
            Vector3f port = new Vector3f(), normal = new Vector3f(), bore = new Vector3f(), v = new Vector3f();
            List<Integer> shown = new ArrayList<>();
            int n = 0;
            for (int i = 0; i < count; i++) {
                float weight = timeline.weight(i * STEP);
                if (weight > 0.05F) shown.add(i);
                if (weight < 0.999F || open[i] <= ChamberView.MIN_OPEN) continue;
                port.add(seats[i].getTranslation(v));
                normal.add(seats[i].transformDirection(side, v).normalize());
                bore.add(seats[i].transformDirection(forward, v).normalize());
                n++;
            }
            if (n == 0) {
                reference[chamber.seat].getTranslation(port);
                reference[chamber.seat].transformDirection(side, normal);
                reference[chamber.seat].transformDirection(forward, bore);
                n = 1;
            }
            List<Look> looks = new ArrayList<>();
            int every = (shown.size() + LOOKS - 1) / LOOKS;
            for (int k = 0; k < shown.size(); k += Math.max(every, 1)) {
                int i = shown.get(k);
                Vector3f at = seats[i].getTranslation(new Vector3f());
                Vector3f along = seats[i].transformDirection(forward, new Vector3f()).normalize();
                Vector3f out = seats[i].transformDirection(side, new Vector3f()).normalize();
                Vector3f[] round = new Vector3f[ROUND_M.length], receiver = new Vector3f[RECEIVER_M.length];
                for (int j = 0; j < round.length; j++) {
                    round[j] = new Vector3f(at).fma(ROUND_M[j] / metres, along);
                }
                for (int j = 0; j < receiver.length; j++) {
                    receiver[j] = new Vector3f(at).fma(RECEIVER_M[j] / metres, along)
                            .fma(RECEIVER_OUT_M / metres, out);
                }
                looks.add(new Look(timeline.weight(i * STEP), open[i] > ChamberView.MIN_OPEN
                        && Timeline.active(open, i, false),
                        new Matrix4f(seats[i]).mul(new Matrix4f(reference[chamber.seat]).invertAffine()), at, hands[i],
                        round, receiver));
            }
            return new Plan(port.div(n), normal.normalize(), bore.normalize(), overTop ? FACE_OVER_TOP : FACE,
                    looks.toArray(Look[]::new), body, timeline);
        }

        /**
         * Offset with the gun posed at {@code view} (model -> view, metres): of the {@code TRIALS} that bring no part of
         * the gun up to the eye and leave no judged frame worse than unmoved ({@link Seen#worse}), the smallest that
         * shows the round best; none shows it better by {@link #GAIN} => none.
         */
        Offset solve(Matrix4fc view, Stance stance, Offset out) {
            if (memo.stance == null || !memo.stance.same(stance) || !memo.view.equals(view, 1e-4F)) {
                choose(view, stance, memo.offset);
                memo.view.set(view);
                memo.stance = stance.copy();
            }
            return out.set(memo.offset);
        }

        private void choose(Matrix4fc view, Stance stance, Offset out) {
            Vector3f at = view.transformPosition(port, new Vector3f());
            Vector3f facing = view.transformDirection(normal, new Vector3f()).normalize();
            Vector3f along = view.transformDirection(forward, new Vector3f()).normalize();
            Offset trial = new Offset(), unmoved = new Offset();
            Seen[] base = new Seen[looks.length], seen = new Seen[looks.length];
            for (int i = 0; i < looks.length; i++) base[i] = see(view, stance, looks[i], unmoved);
            float floor = Math.min(near(view, unmoved), NEAR_M) - 1e-3F;
            float best = shows(at, facing, unmoved, base) + GAIN - BETTER;
            out.zero();
            trials:
            for (float[] t : TRIALS) {
                PortPresentation.solve(at, facing, along, face, t[0], t[1], t[2], trial);
                if (trial.none() || near(view, trial) < floor) continue;
                for (int i = 0; i < looks.length; i++) {
                    seen[i] = see(view, stance, looks[i], trial);
                    if (seen[i].worse(base[i])) continue trials;
                }
                float shows = shows(at, facing, trial, seen);
                if (shows > best + BETTER) {
                    best = shows;
                    out.set(trial);
                }
            }
        }

        /**
         * How well the round shows, 0..1: the port's turn toward the eye times the share of the round no arm hides, over
         * the stroke frames (none: all).
         */
        private float shows(Vector3fc at, Vector3fc facing, Offset offset, Seen[] seen) {
            Vector3f n = offset.rotation(1, new Quaternionf()).transform(new Vector3f(facing));
            Vector3f eye = new Vector3f(at).add(offset.shift).negate().normalize();
            float turned = Math.clamp(n.dot(eye) + 0.3F, 0, 1);
            boolean strokes = false;
            for (Look look : looks) strokes |= look.stroke;
            float clear = 0;
            int count = 0;
            for (int i = 0; i < looks.length; i++) {
                if (strokes && !looks[i].stroke) continue;
                clear += 1 - seen[i].round;
                count++;
            }
            return count == 0 ? turned : turned * clear / count;
        }

        /** {@code look} with the gun at {@code view} moved by {@code offset} times the frame's share. */
        Seen see(Matrix4fc view, Stance stance, Look look, Offset offset) {
            Offset eased = new Offset().set(offset).mul(look.weight);
            Matrix4f moved = eased.apply(new Matrix4f(view), look.seat, 1);
            Vector3f[][] bones = arms(view, moved, stance, look);
            float near = Float.POSITIVE_INFINITY;
            for (Vector3f[] arm : bones) {
                if (arm == null) continue;
                near = Math.min(near, Math.min(distance(arm[0], arm[1]) - SHOULDER_R,
                        distance(arm[1], arm[2]) - ELBOW_R));
            }
            List<Matrix4f> boxes = new ArrayList<>(body.size());
            List<Box> solid = new ArrayList<>(body.size());
            Matrix4f toView = new Matrix4f();
            for (Box box : body) {
                moved.mul(look.body, toView).mul(box.frame());
                if (Math.abs(toView.determinant3x3()) < 1e-12F) continue; // hidden (scale 0)
                boxes.add(toView.invertAffine(new Matrix4f()));
                solid.add(box);
            }
            Vector3f ray = new Vector3f(), from = new Vector3f(), step = new Vector3f();
            Vector2f t = new Vector2f();
            int arms = 0, armsCentre = 0, screen = 0, centre = 0, middle = 0;
            for (int y = 0; y < RAYS_Y; y++) {
                float v = (y + 0.5F) / RAYS_Y * 2 - 1;
                for (int x = 0; x < RAYS_X; x++) {
                    float u = (x + 0.5F) / RAYS_X * 2 - 1;
                    boolean inner = Math.abs(u) < CENTRE && Math.abs(v) < CENTRE;
                    ray.set(u * stance.tanX, v * stance.tanY, -1).mul(2);
                    boolean arm = behind(bones, ray);
                    boolean hit = arm;
                    for (int b = 0; !hit && b < solid.size(); b++) {
                        Matrix4f inverse = boxes.get(b);
                        inverse.getTranslation(from);
                        inverse.transformDirection(ray, step);
                        hit = Intersectionf.intersectRayAab(from.x, from.y, from.z, step.x, step.y, step.z,
                                solid.get(b).min().x(), solid.get(b).min().y(), solid.get(b).min().z(),
                                solid.get(b).max().x(), solid.get(b).max().y(), solid.get(b).max().z(), t)
                                && t.x < 1 && t.y > 0;
                    }
                    if (arm) arms++;
                    if (hit) screen++;
                    if (!inner) continue;
                    middle++;
                    if (arm) armsCentre++;
                    if (hit) centre++;
                }
            }
            float rays = RAYS_X * RAYS_Y;
            return new Seen(arms / rays, armsCentre / (float) middle, screen / rays, centre / (float) middle,
                    hidden(moved, bones, look.receiver), hidden(moved, bones, look.round), near);
        }

        /** Solved arms of {@code look}, view m, {@code {shoulder, elbow, fist}} each (null: none). */
        private static Vector3f[][] arms(Matrix4fc view, Matrix4fc moved, Stance stance, Look look) {
            Vector3f[][] out = new Vector3f[2][];
            // hand frames and poles keep the unmoved gun's turn, as drawn ({@link HandFrame#armTurn})
            Quaternionf turn = view.getNormalizedRotation(new Quaternionf());
            ArmViewPose.Bend bend = new ArmViewPose.Bend();
            for (int side = 0; side < 2; side++) {
                Hand hand = look.hands[side];
                if (hand == null) continue;
                Vector3f wrist = moved.transformPosition(hand.wrist, new Vector3f());
                Vector3f shoulder = new Vector3f(stance.shoulders[side]), elbow = new Vector3f();
                Quaternionf frame = hand.frame == null ? null : new Quaternionf(turn).mul(hand.frame);
                Vector3f pole = hand.pole == null
                        ? new Vector3f(side == 0 ? ArmViewPose.RIGHT_POLE : ArmViewPose.LEFT_POLE)
                        : hand.hinted ? moved.transformPosition(hand.pole, new Vector3f()).sub(shoulder)
                        : turn.transform(new Vector3f(hand.pole));
                bend.reset();
                bend.limits(stance.limits);
                ArmViewPose.solve(wrist, frame, shoulder, pole, hand.hinted && hand.pole != null, ARMS, stance.minReach,
                        ArmViewPose.MAX_REACH, bend, 0, new Matrix4f(), new Matrix4f(), elbow);
                out[side] = new Vector3f[]{shoulder, elbow, wrist};
            }
            return out;
        }

        /** Share of {@code points} (model space) an arm hides from the eye. */
        private static float hidden(Matrix4fc moved, Vector3f[][] arms, Vector3fc[] points) {
            Vector3f p = new Vector3f();
            int hidden = 0;
            for (Vector3fc point : points) {
                if (behind(arms, moved.transformPosition(point, p).mul(0.97F))) hidden++;
            }
            return points.length == 0 ? 0 : hidden / (float) points.length;
        }

        /** m from the eye to the nearest of the {@link #body}'s boxes, the gun moved by {@code offset}. */
        float near(Matrix4fc view, Offset offset) {
            Matrix4f moved = offset.apply(new Matrix4f(view), port, 1), toView = new Matrix4f(), inverse = new Matrix4f();
            Vector3f p = new Vector3f();
            float nearest = Float.POSITIVE_INFINITY;
            for (Box box : body) {
                moved.mul(box.frame(), toView);
                if (Math.abs(toView.determinant3x3()) < 1e-12F) continue; // hidden (scale 0)
                toView.invertAffine(inverse).getTranslation(p).max(box.min()).min(box.max());
                nearest = Math.min(nearest, toView.transformPosition(p).length());
            }
            return nearest;
        }
    }

    private static boolean behind(Vector3f[][] arms, Vector3fc point) {
        for (Vector3f[] arm : arms) {
            if (arm != null && (hides(point, arm[0], arm[1], SHOULDER_R, ELBOW_R)
                    || hides(point, arm[1], arm[2], ELBOW_R, FIST_R))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bone {@code a}-{@code b}, {@code ra} to {@code rb} thick (m radius), crosses the line from the eye to
     * {@code point}.
     */
    static boolean hides(Vector3fc point, Vector3fc a, Vector3fc b, float ra, float rb) {
        Vector3f on = new Vector3f(), line = new Vector3f();
        float d2 = Intersectionf.findClosestPointsLineSegments(0, 0, 0, point.x(), point.y(), point.z(), a.x(), a.y(),
                a.z(), b.x(), b.y(), b.z(), line, on);
        float length = a.distance(b);
        float r = length < 1e-6F ? ra : ra + (rb - ra) * on.distance(a) / length;
        return d2 < r * r;
    }

    /** m from the eye to the segment {@code a}-{@code b}. */
    private static float distance(Vector3fc a, Vector3fc b) {
        Vector3f ab = new Vector3f(b).sub(a);
        float l = ab.lengthSquared();
        float t = l < 1e-12F ? 0 : Math.clamp(-a.dot(ab) / l, 0, 1);
        return ab.mul(t).add(a).length();
    }

    /** One box of the gun's mesh: {@code frame} (box -> model space), its corners. */
    record Box(Matrix4fc frame, Vector3fc min, Vector3fc max) {
    }

    /** View-space move of the gun about its port: {@code turn} = axis x radians, {@code shift} m. */
    static final class Offset {
        final Vector3f turn = new Vector3f(), shift = new Vector3f();
        private final Quaternionf q = new Quaternionf();
        private final Matrix4f m = new Matrix4f();
        private final Vector3f at = new Vector3f(), local = new Vector3f();

        Offset zero() {
            turn.zero();
            shift.zero();
            return this;
        }

        Offset set(Offset o) {
            turn.set(o.turn);
            shift.set(o.shift);
            return this;
        }

        Offset mul(float s) {
            turn.mul(s);
            shift.mul(s);
            return this;
        }

        /**
         * Share of the forearm twist let go (as {@link GunRig#freeRoll} does): a gun moved toward straight arms winds
         * the forearm up; a fingerless fist rolling free of the grip does not show.
         */
        float freeTwist() {
            return FREE_TWIST * Math.min(1, shift.length() / MOVE_X);
        }

        boolean none() {
            return turn.lengthSquared() < 1e-10F && shift.lengthSquared() < 1e-10F;
        }

        /** {@code turn} mirrored across view X by {@code side} (1 right shoulder .. -1 left) -> {@code out}. */
        Quaternionf rotation(float side, Quaternionf out) {
            float x = turn.x, y = side * turn.y, z = side * turn.z;
            float angle = (float) Math.sqrt(x * x + y * y + z * z);
            return angle < 1e-6F ? out.identity() : out.rotationAxis(angle, x / angle, y / angle, z / angle);
        }

        /**
         * {@code gun} (model -> view) turned about its drawn {@code port} (model space) and shifted;
         * {@code side}: {@link #rotation}.
         */
        Matrix4f apply(Matrix4f gun, Vector3fc port, float side) {
            gun.transformPosition(port, at);
            m.translation(at.x + side * shift.x, at.y + shift.y, at.z + shift.z).rotate(rotation(side, q))
                    .translate(local.set(at).negate());
            return gun.mulLocal(m);
        }
    }

    /**
     * Offset presenting a port at {@code port} (view m, eye at the origin, -Z ahead) facing {@code normal} on a bore
     * pointing {@code forward}. Within {@code face} deg of the eye's side of the bore and in view => none. Else: moved
     * {@code move} of the way to the presenting spot, canted about the bore (at most {@code maxRoll} deg), tipped
     * toward the eye ({@code maxTip}).
     */
    static Offset solve(Vector3fc port, Vector3fc normal, Vector3fc forward, float face, float move, float maxRoll,
                        float maxTip, Offset out) {
        out.zero();
        Vector3f back = new Vector3f(forward).normalize().negate();
        Vector3f n = new Vector3f(normal);
        n.fma(-n.dot(back), back);
        if (n.lengthSquared() < 1e-12F) return out;
        n.normalize();
        Vector3f eye = new Vector3f(port).negate().normalize();
        float depth = Math.max(-port.z(), 0.05F);
        float unseen = Math.max(smooth((port.z() + 0.22F) / 0.08F),
                Math.max(smooth((Math.abs(port.x()) / depth - 0.55F) / 0.2F), smooth((-port.y() / depth - 0.55F) / 0.2F)));
        Vector3f side = new Vector3f(eye).fma(-eye.dot(back), back);
        float turned = side.lengthSquared() < 1e-10F ? 0 : deg(n.angle(side));
        float need = Math.max(smooth((turned - face) / FACE_BLEND), unseen);
        if (need <= 0) return out;
        out.shift.set(Math.clamp(port.x(), MIN_X, MAX_X), Math.clamp(port.y(), MIN_Y, MAX_Y), Math.min(port.z(), AHEAD))
                .sub(port);
        out.shift.set(Math.clamp(out.shift.x, -MOVE_X, MOVE_X), Math.clamp(out.shift.y, -MOVE_Y, MOVE_Y),
                Math.clamp(out.shift.z, -MOVE_Z, MOVE_Z)).mul(move);
        eye.set(port).add(out.shift).negate().normalize();
        // cant: about the bore, the port's side toward the eye's
        Vector3f toward = new Vector3f(eye).fma(-eye.dot(back), back);
        float roll = deg((float) Math.atan2(new Vector3f(n).cross(toward).dot(back), n.dot(toward)));
        // dead opposite either way round: a right-hand port goes up and over
        if (roll < -150) roll += 360;
        roll = Math.signum(roll) * Math.clamp(Math.abs(roll) - ROLL_SLACK, 0, maxRoll);
        Quaternionf q = new Quaternionf().rotationAxis(rad(roll), back.x, back.y, back.z);
        q.transform(n);
        float tip = Math.clamp(deg(n.angle(eye)) - TIP_TARGET, 0, maxTip);
        Vector3f axis = new Vector3f(n).cross(eye);
        if (tip > 0 && axis.lengthSquared() > 1e-10F) {
            axis.normalize();
            q.premul(new Quaternionf().rotationAxis(rad(tip), axis.x, axis.y, axis.z));
        }
        if (q.w < 0) q.set(-q.x, -q.y, -q.z, -q.w);
        float angle = 2 * (float) Math.acos(Math.min(q.w, 1));
        Vector3f v = new Vector3f(q.x, q.y, q.z);
        if (v.lengthSquared() > 1e-12F) out.turn.set(v.normalize(angle));
        return out.mul(need);
    }

    /**
     * Drawn offset of one hand: critically damped follower of the target, so a cancelled action, a step boundary or a
     * switch between actions never jerks the gun.
     */
    static final class Follow {
        /** rad/s: settles ~6/omega s without overshoot; faster back out of the way of a shot. */
        static final float OMEGA = 22, FIRE_OMEGA = 45;
        /** s the follower trails a moving target: targets are read this far ahead. */
        static final float TRAIL = 2 / OMEGA;

        final Offset shown = new Offset();
        private final float[] x = new float[6], v = new float[6];
        private float at = Float.NaN;
        @Nullable
        private Object gun;
        private int holder;

        /** {@code shown} toward {@code target} at time {@code now} s; another gun or holder starts from none. */
        Offset step(Object gun, int holder, float now, Offset target, boolean firing) {
            if (gun != this.gun || holder != this.holder || !(now >= at - 1e-4F)) {
                this.gun = gun;
                this.holder = holder;
                Arrays.fill(x, 0);
                Arrays.fill(v, 0);
                at = now;
            }
            float dt = Math.clamp(now - at, 0, 0.25F), omega = firing ? FIRE_OMEGA : OMEGA;
            at = now;
            float decay = (float) Math.exp(-omega * dt);
            for (int i = 0; i < 6; i++) {
                float to = i < 3 ? target.turn.get(i) : target.shift.get(i - 3);
                float gap = x[i] - to, c = v[i] + omega * gap;
                x[i] = to + (gap + c * dt) * decay;
                v[i] = (v[i] - omega * c * dt) * decay;
            }
            shown.turn.set(x[0], x[1], x[2]);
            shown.shift.set(x[3], x[4], x[5]);
            return shown;
        }
    }

    static float smooth(float f) {
        f = Math.clamp(f, 0, 1);
        return f * f * (3 - 2 * f);
    }

    private static float deg(float rad) {
        return (float) Math.toDegrees(rad);
    }

    private static float rad(float deg) {
        return (float) Math.toRadians(deg);
    }
}
