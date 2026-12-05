package com.wf.mineassault.view;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Per-arm solver goals, view space; [right, left] = arm index. Zero allocation. */
final class ArmGoals {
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
