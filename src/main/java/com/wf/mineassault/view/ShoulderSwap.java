package com.wf.mineassault.view;

import com.wf.mineassault.anim.GunPoser;
import com.wf.mineassault.pack.MotionChannel;
import com.wf.mineassault.pack.RigNode;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

import java.lang.Math;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * Left-shoulder viewmodel, {@code w} = {@link com.wf.ahf.stance.AhfStance#shoulder} (0 right .. 1 left). Gun
 * moved rigidly, never reflected (sights, PiP, decals, culling intact); past {@link #ARMS} the arms swap. Not
 * thread-safe (scratch).
 */
final class ShoulderSwap {
    /** View m at w = 0.5: hides the arms changing sides. */
    static final float DIP = 0.35F;
    /** w past which the left arm holds grip_right. */
    static final float ARMS = 0.5F;

    static boolean left(float w) {
        return w > ARMS;
    }

    /** m, right-shoulder hand -> part: held at or under NEAR, free from FAR ({@link #onParts}). */
    static final float NEAR = 0.04F, FAR = 0.08F;
    /**
     * m/s, {@link Carry} change beyond the hand's own speed: belt guides / launcher rounds sit 0.2-0.3 m off their
     * mirror => a hand sweeping past stepped 0.19 m per 60 Hz frame (MG42 unload); flat 1 m/s => hand 0.17 m off the
     * belt.
     */
    static final float CARRY_SPEED = 1;

    private static final Matrix4f D = new Matrix4f(), INV = new Matrix4f(), PART = new Matrix4f();
    private static final Vector3f P = new Vector3f(), SHIFT = new Vector3f();
    private static final Vector3f T = new Vector3f();
    private static final Quaternionf Q = new Quaternionf(), W = new Quaternionf();

    private ShoulderSwap() { }

    /**
     * View pose {@code x} moved by w of D = S x S x^-1, S = diag(-1, 1, 1), dipped by {@link #DIP} sin(pi w).
     * Decomposing x FORBIDDEN: model handedness flip => camera inside the gun.
     */
    static Matrix4f pose(Matrix4f x, float w) {
        mirrorX(D.set(x)).mul(x.invertAffine(INV));
        D.getUnnormalizedRotation(Q).normalize();
        D.getTranslation(T).mul(w);
        T.y -= DIP * (float) Math.sin(Math.PI * w);
        return x.mulLocal(D.translationRotate(T.x, T.y, T.z, W.identity().slerp(Q, w)));
    }

    private static final Matrix4f MOVE = new Matrix4f(), REST = new Matrix4f();

    /**
     * {@code x} moved rigidly by {@link #pose} of {@code rest} (x without input motion: sway, aim lag, recoil, swing,
     * inertia) => motion carried, never mirrored. Move from x itself mirrors it: inverted mouse / strafe response.
     */
    static Matrix4f pose(Matrix4f x, Matrix4fc rest, float w) {
        pose(MOVE.set(rest), w).mul(REST.set(rest).invertAffine());
        return x.mulLocal(MOVE);
    }

    private static final Vector3f EYE = new Vector3f();
    private static final Quaternionf LINE = new Quaternionf(), TURN = new Quaternionf();

    /**
     * Mirror plane, gun space, for {@link #pose(Matrix4f, Matrix4fc, float)}'s {@code rest} (rest x plane): bore plane
     * through {@code bore} (hip) -> sight eye frame {@code pAds}^-1 (ADS) by {@code ads}. Full ADS => move = identity =>
     * sight picture == right shoulder for any sight offset / yaw / cant; gun plane at ADS => off-centre sight off the
     * axis (HK417, Hecate II). Arms + body motion mirror about the same plane ({@link #mirror}).
     */
    static Matrix4f plane(Matrix4fc pAds, float ads, Vector3fc bore, Matrix4f out) {
        pAds.invertAffine(out).getTranslation(EYE).sub(bore).mul(ads).add(bore);
        out.getUnnormalizedRotation(LINE).normalize();
        return out.translationRotate(EYE.x, EYE.y, EYE.z, TURN.identity().slerp(LINE, ads));
    }

    /** S m S. */
    static Matrix4f mirrorX(Matrix4f m) {
        return GunPoser.mirrorX(m);
    }

    private static final Matrix4f PLANE_INV = new Matrix4f();

    /**
     * S {@code m} M, M = {@code plane} S {@code plane}^-1 (model reflection about {@link #plane}). At w = 1, mirror of
     * the {@link #pose}d gun = the right-shoulder pose: arm frames, poles, hints read through it => a hand on contact h
     * lands on the drawn gun's M h.
     */
    static Matrix4f mirror(Matrix4f m, Matrix4fc plane) {
        return mirrorX(m.mul(plane)).mul(plane.invertAffine(PLANE_INV));
    }

    /**
     * One grip side's arm inputs (view space, read through {@link #mirrorX}, unmirrored palette) -> the other arm's:
     * exact mirror of the right-shoulder arm. Drawn gun unreflected => hand on an off-centre contact lands 2|x| (rest,
     * {@link Motion} frame) across.
     */
    static void arm(Vector3f wrist, Vector3f shoulder, Vector3f pole, @Nullable Quaternionf hand) {
        wrist.x = -wrist.x;
        shoulder.x = -shoulder.x;
        pole.x = -pole.x;
        if (hand != null) hand.set(hand.x, -hand.y, -hand.z, hand.w);
    }

    /**
     * Nodes a hand works: per part channel its grab role (else the part), stock grab, belt guides; {@code slot} node name ->
     * palette slot.
     */
    static int[] parts(SemanticRig semantic, ToIntFunction<String> slot) {
        Stream<RigNode> channels = Arrays.stream(MotionChannel.values()).filter(c -> c.part() != null)
                .map(c -> c.grab() != null && semantic.get(c.grab()) != null ? semantic.get(c.grab())
                        : semantic.get(c.part()))
                .filter(Objects::nonNull);
        Stream<RigNode> others = Stream.concat(Stream.ofNullable(semantic.get(RigRole.STOCK_GRAB)),
                semantic.beltGuides().stream());
        return Stream.concat(channels, others).mapToInt(n -> slot.applyAsInt(n.gltfNodeName()))
                .distinct().toArray();
    }

    /**
     * Mirrored {@code wrist} (view) carried onto the drawn {@code parts} the hand holds: + w (T(wrist) - wrist), T =
     * drawn part (motion-mirrored, through {@code drawn}) x its mirror image^-1 (through {@code right}); w by
     * right-shoulder distance {@code rightWrist} -> part ({@link #NEAR}..{@link #FAR}) x {@code weight}, summed to at
     * most 1; hidden parts skipped. Side parts (charging handle, belt feed, pump, bolt) otherwise miss by 2|x| (rest).
     */
    static void onParts(Vector3f wrist, Vector3fc rightWrist, float weight, Matrix4fc right, Matrix4fc drawn,
                        Matrix4f[] unmirrored, Matrix4f[] mirrored, int[] parts, UnderParts under, Carry carry,
                        float dt) {
        SHIFT.zero();
        float total = 0;
        for (int slot : parts) {
            total += onPart(wrist, rightWrist, right, drawn, unmirrored[slot], mirrored[slot], 0);
        }
        for (int i = 0; i < under.count; i++) {
            total += onPart(wrist, rightWrist, right, drawn, under.unmirrored[i], under.mirrored[i], under.reach[i]);
        }
        if (total > 1) SHIFT.div(total);
        wrist.add(carry.step(SHIFT.mul(weight), rightWrist, dt));
    }

    private static float onPart(Vector3f wrist, Vector3fc rightWrist, Matrix4fc right, Matrix4fc drawn,
                               Matrix4f unmirrored, Matrix4f mirrored, float reach) {
        if (Math.abs(unmirrored.determinant3x3()) < 1e-9F) return 0; // hidden (scale 0)
        right.transformPosition(unmirrored.getTranslation(P));
        float t = Math.clamp((FAR + reach - P.distance(rightWrist)) / (FAR - NEAR), 0, 1);
        if (t == 0) return 0;
        float w = t * t * (3 - 2 * t);
        mirrorX(PART.set(right).mul(unmirrored)).invertAffine();
        INV.set(drawn).mul(mirrored).mul(PART, PART);
        SHIFT.fma(w, PART.transformPosition(P.set(wrist)).sub(wrist));
        return w;
    }

    /** Armed underbarrel's nodes a hand works, gun model space; {@code reach}: m added to {@link #NEAR} / {@link #FAR}. */
    static final class UnderParts {
        /** Hand on a 40 mm round's side: its base ~0.08 m away. */
        static final float ROUND_REACH = 0.08F;
        final Matrix4f[] unmirrored = {new Matrix4f(), new Matrix4f(), new Matrix4f()};
        final Matrix4f[] mirrored = {new Matrix4f(), new Matrix4f(), new Matrix4f()};
        final float[] reach = new float[3];
        int count;

        void add(Matrix4fc before, Matrix4fc posedBefore, Matrix4fc after, Matrix4fc posedAfter, float reach) {
            before.mul(posedBefore, unmirrored[count]);
            after.mul(posedAfter, mirrored[count]);
            this.reach[count++] = reach;
        }
    }

    /**
     * Left shoulder: underbarrel round {@code held} (launcher space, rest {@code rest}): its motion relative to the
     * barrel (motion {@code barrel}) mirrored about the gun's plane x = {@code plane} => still in the tilted barrel's
     * bore once seated; whole motion mirrored from {@link #ROUND_OFF} m off the seat ({@code unit} m per unit) => in the
     * mirrored hand. {@code frame}: launcher -> gun model space.
     */
    static Matrix4f mirrorRound(Matrix4f held, Matrix4fc rest, Matrix4fc barrel, Matrix4fc frame, float plane,
                                float unit) {
        Matrix4f seat = new Matrix4f(barrel).mul(rest);
        float off = seat.getTranslation(P).distance(held.getTranslation(T)) * unit;
        float t = Math.clamp((off - ROUND_IN) / (ROUND_OFF - ROUND_IN), 0, 1);
        Matrix4f far = mirrorIn(new Matrix4f(held).mul(new Matrix4f(rest).invertAffine()), frame, plane).mul(rest);
        Matrix4f near = mirrorIn(new Matrix4f(barrel).invertAffine().mul(held).mul(new Matrix4f(rest).invertAffine()),
                frame, plane).mulLocal(barrel).mul(rest);
        return held.set(near.lerp(far, t * t * (3 - 2 * t)));
    }

    private static final float ROUND_IN = 0.12F, ROUND_OFF = 0.4F;

    /** Launcher-space motion {@code m} mirrored about the gun plane. */
    private static Matrix4f mirrorIn(Matrix4f m, Matrix4fc frame, float plane) {
        m.mulLocal(frame).mul(new Matrix4f(frame).invertAffine());
        return GunPoser.mirrorX(m, plane).mulLocal(new Matrix4f(frame).invertAffine()).mul(frame);
    }

    /**
     * One hand's {@link #onParts} shift, eased at {@link #CARRY_SPEED} + the right-shoulder hand's speed; unset => jumps
     * to the target (swap frame).
     */
    static final class Carry {
        private final Vector3f shift = new Vector3f(), hand = new Vector3f();
        private boolean set;

        void reset() {
            set = false;
        }

        Vector3fc step(Vector3fc target, Vector3fc rightWrist, float dt) {
            float moved = hand.distance(rightWrist);
            hand.set(rightWrist);
            if (!set) {
                set = true;
                return shift.set(target);
            }
            float d = shift.distance(target), max = CARRY_SPEED * dt + moved;
            return d <= max ? shift.set(target) : shift.lerp(target, max / d);
        }
    }
}
