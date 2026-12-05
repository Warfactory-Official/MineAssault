package com.wf.mineassault.anim;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Main / support hand goals of a solved {@link GunPoser}, gun model units; one rule for the server rig
 * ({@link ServerGunMotion}) and the drawn arms ({@code view.ThirdPersonArmAdapter}).
 * <p>
 * Order: support = hand -> {@code leftHold} toward grip_left -> {@code rightWork} toward the main hand.
 * Non-commutative lerps.
 */
public final class ArmGoals {
    public final Vector3f main = new Vector3f(), support = new Vector3f();
    /** {@link #main} set: hand oriented or {@code mainRest}. */
    public boolean hasMain;
    /** {@link #support} set: hand, {@code supportRest} or main-hand work. */
    public boolean hasSupport;
    /** {@link #support} drives the arm: hand, active rest, or main-hand work. */
    public boolean supportActive;
    private final Vector3f rightGrip = new Vector3f(), leftGrip = new Vector3f();

    /**
     * @param poser       after {@link GunPoser#resolveHands}; null => rests only
     * @param mainRest    main goal without a hand; null => none
     * @param supportRest support goal without a hand; null => none
     * @param restActive  {@code supportRest} drives the arm (else a goal only)
     */
    public void solve(@Nullable GunPoser poser, boolean leftShoulder, @Nullable Vector3fc mainRest,
                      @Nullable Vector3fc supportRest, boolean restActive) {
        Vector3fc mainHand = poser == null ? null : poser.hand(0);
        Vector3fc supportHand = poser == null ? null : poser.hand(1);
        boolean work = leftShoulder && mainHand != null;
        boolean rightGripped = work && poser.rightGrip(rightGrip);
        float hold = rightGripped ? poser.rightWork(true) : 0;
        float rightWork = rightGripped ? poser.rightWork(false) : 0;
        boolean leftGripped = work && supportHand != null && poser.leftGrip(leftGrip);
        float leftWork = leftGripped ? poser.leftWork(false) : 0;
        float leftHold = leftGripped ? poser.leftWork(true) : 0;

        hasMain = mainHand != null || mainRest != null;
        if (mainHand != null) {
            main.set(mainHand);
            if (hold > 0) main.lerp(rightGrip, hold);
            if (leftWork > 0) main.lerp(supportHand, leftWork);
        } else if (mainRest != null) {
            main.set(mainRest);
        }

        if (supportHand != null) {
            support.set(supportHand);
            if (leftHold > 0) support.lerp(leftGrip, leftHold);
            hasSupport = supportActive = true;
        } else if (supportRest != null) {
            support.set(supportRest);
            hasSupport = true;
            supportActive = restActive;
        } else {
            hasSupport = supportActive = false;
        }
        if (rightWork > 0) {
            if (hasSupport) support.lerp(mainHand, supportActive ? rightWork : 1);
            else support.set(mainHand);
            hasSupport = supportActive = true;
        }
    }
}
