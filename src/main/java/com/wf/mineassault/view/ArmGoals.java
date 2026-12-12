package com.wf.mineassault.view;

import com.wf.mineassault.aim.Ease;
import org.jetbrains.annotations.Nullable;
import org.joml.*;

/** Per-arm solver goals, view space; [right, left] = arm index. Zero allocation. */
final class ArmGoals {
    /**
     * Camera pitch, deg: gun arm upper arm turned toward the drawn first-person body shoulder ({@code FirstPersonBody#shoulder})
     * over this range ({@code ArmViewPose#reroot}: fist, forearm, elbow, hinge of the level solve kept). Camera rides the spine
     * there => body shoulder under the eye, view shoulder off it. Solving from the moved shoulder FORBIDDEN: forearm
     * turned about the fixed fist 17-50 deg, elbow 28 cm (AKM hip, pitch 50-90).
     */
    static final float BODY_SHOULDER_FROM = 35, BODY_SHOULDER_TO = 75;

    /** {@link #BODY_SHOULDER_FROM} .. {@link #BODY_SHOULDER_TO} weight of camera {@code pitch}, deg. */
    static float bodyShoulder(float pitch) {
        return Ease.smooth(java.lang.Math.clamp((pitch - BODY_SHOULDER_FROM) / (BODY_SHOULDER_TO - BODY_SHOULDER_FROM), 0, 1));
    }

    final Vector3f[] wrist = {new Vector3f(), new Vector3f()}, shoulder = {new Vector3f(), new Vector3f()},
            pole = {new Vector3f(), new Vector3f()};
    final Quaternionf[] hand = {new Quaternionf(), new Quaternionf()};
    final boolean[] oriented = new boolean[2], hinted = new boolean[2];

    private final boolean[] held = new boolean[2], heldOriented = new boolean[2], heldHinted = new boolean[2];
    private final Vector3f[] heldWrist = {new Vector3f(), new Vector3f()}, heldPole = {new Vector3f(), new Vector3f()};
    private final Quaternionf[] heldHand = {new Quaternionf(), new Quaternionf()};
    private final Quaternionf frameRot = new Quaternionf(), carriedHand = new Quaternionf();
    private final Matrix4f frameInverse = new Matrix4f();
    private final Vector3f carriedWrist = new Vector3f(), carriedPole = new Vector3f();

    /** {@code arm}'s goal -> the given one by {@code w}; orientation / hinted switch at w 0.5. */
    void blend(int arm, float w, Vector3fc wrist, Vector3fc shoulder, Vector3fc pole, @Nullable Quaternionfc hand,
               boolean hinted) {
        this.wrist[arm].lerp(wrist, w);
        this.shoulder[arm].lerp(shoulder, w);
        this.pole[arm].lerp(pole, w);
        if (hand != null && oriented[arm]) {
            this.hand[arm].slerp(hand, w);
        } else if (w > 0.5F) {
            oriented[arm] = hand != null;
            if (hand != null) this.hand[arm].set(hand);
        }
        if (w > 0.5F) this.hinted[arm] = hinted;
    }

    /** Held goals forgotten (arms swapped sides). */
    void forgetHeld() {
        held[0] = held[1] = false;
    }

    /**
     * {@code other} arm against the gun body {@code frame} (view): {@code hold <= 0} => its goal stored in body
     * space, false; else goal -> stored goal carried by the body by {@code hold} (none stored => untouched), true.
     */
    boolean carry(int other, float hold, Matrix4f frame) {
        frame.getUnnormalizedRotation(frameRot).normalize();
        if (hold <= 0) {
            frame.invertAffine(frameInverse).transformPosition(wrist[other], heldWrist[other]);
            frameRot.transformInverse(pole[other], heldPole[other]);
            frameRot.conjugate(heldHand[other]).mul(hand[other]);
            heldOriented[other] = oriented[other];
            heldHinted[other] = hinted[other];
            held[other] = true;
            return false;
        }
        if (held[other]) {
            frame.transformPosition(heldWrist[other], carriedWrist);
            frameRot.transform(heldPole[other], carriedPole);
            blend(other, hold, carriedWrist, shoulder[other], carriedPole,
                    heldOriented[other] ? carriedHand.set(frameRot).mul(heldHand[other]) : null, heldHinted[other]);
        }
        return true;
    }
}
