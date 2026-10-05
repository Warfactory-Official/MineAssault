package com.wf.mineassault.client.view;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * First-person player arm solve ({@link PlayerArms} model): shoulder = vanilla arm part pivot against a standing eye;
 * joints upper (shoulder) -> lower (elbow, forearm + fist rigid) -> fist end = wrist goal. Joint frames: +Y down the bone;
 * hanging rest = Rz(pi) in view space. Not thread-safe (scratch).
 */
final class ArmViewPose {
    /** Vanilla shoulder placement: model px, m (PlayerRenderer 0.9375 scale). */
    static final float PX = 0.9375F / 16F;
    /** LivingEntityRenderer model origin offset, blocks; standing eye height, m. */
    private static final float MODEL_OFFSET = 1.501F, EYE_HEIGHT = 1.62F;
    /** Fraction of full reach the solver bends to; past it the shoulder slides toward the wrist (arm keeps length). */
    static final float MAX_REACH = 0.995F;
    /** Natural elbow direction, view space; blended under the hand-axis preference ({@link #POLE_BIAS}). */
    static final Vector3fc RIGHT_POLE = new Vector3f(0.6F, -1, 0.2F);
    static final Vector3fc LEFT_POLE = new Vector3f(-0.6F, -1, 0.2F);
    static final float POLE_BIAS = 0.5F;
    private static final Vector3fc ARM_AXIS = new Vector3f(0, 1, 0);
    private static final Quaternionfc REST = new Quaternionf().rotationZ((float) Math.PI);

    private static final Vector3f DIR = new Vector3f();
    private static final Vector3f PERP = new Vector3f();
    private static final Vector3f T = new Vector3f();
    private static final Vector3f FOREARM = new Vector3f();
    private static final Vector3f UPPER = new Vector3f();
    private static final Quaternionf Q = new Quaternionf();
    private static final Quaternionf UPPER_Q = new Quaternionf();
    private static final Quaternionf LOWER_Q = new Quaternionf();

    private ArmViewPose() { }

    /** Vanilla shoulder pivot of {@code arm} (initial pose) from a standing eye, view space, m. */
    /**
     * Pistol hold: no palm to wrap the grip => folded elbows read broken; arm kept this near straight (fraction of its
     * length), shoulder moved back instead. Not anatomical; reads right in view.
     */
    static final float PISTOL_REACH = 0.92F;

    static Vector3f shoulder(ModelPart arm, Vector3f out) {
        PartPose pose = arm.getInitialPose();
        return out.set(-pose.x * PX, 0.9375F * (MODEL_OFFSET - pose.y / 16F) - EYE_HEIGHT, pose.z * PX);
    }

    /** Classic-model shoulder ({@code PlayerModel} arm offset (+-5, 2, 0) px) for callers without the skin's part. */
    static Vector3f shoulder(boolean left, Vector3f out) {
        return out.set((left ? -5 : 5) * PX, 0.9375F * (MODEL_OFFSET - 2F / 16F) - EYE_HEIGHT, 0);
    }

    /** Hand frame without authored orientation: arm +Y from the shoulder toward the wrist, minimal swing from rest. */
    static Quaternionf towardWrist(Vector3fc wrist, Vector3fc shoulder, Quaternionf out) {
        DIR.set(wrist).sub(shoulder);
        if (DIR.lengthSquared() < 1e-10F) return out.set(REST);
        return out.set(REST).premul(Q.rotationTo(REST.transform(T.set(ARM_AXIS)), DIR.normalize()));
    }

    /**
     * Solves one arm to the fist end {@code wrist}. {@code hand}: hand frame (+Y forearm -> fist) or null. Elbow pole =
     * where the forearm would lie along the hand's +Y, biased toward {@code pole}; forearm = hand frame swung minimally
     * onto the solved forearm (keeps its roll); upper arm = forearm swung minimally onto the upper axis.
     * {@code shoulder} is rewritten when the wrist is out of reach, or nearer than {@code minReach} x arm length (shoulder
     * slides back along the arm line instead of the elbow folding). Joint frames out: {@code upper} at the shoulder,
     * {@code lower} at {@code elbow}.
     */
    static void solve(Vector3fc wrist, @Nullable Quaternionfc hand, Vector3f shoulder, Vector3fc pole,
                      PlayerArms.Lengths lengths, Matrix4f upper, Matrix4f lower, Vector3f elbow) {
        solve(wrist, hand, shoulder, pole, lengths, 0, upper, lower, elbow);
    }

    static void solve(Vector3fc wrist, @Nullable Quaternionfc hand, Vector3f shoulder, Vector3fc pole,
                      PlayerArms.Lengths lengths, float minReach, Matrix4f upper, Matrix4f lower, Vector3f elbow) {
        float l1 = lengths.upper(), l2 = lengths.forearm();
        DIR.set(wrist).sub(shoulder);
        float d = DIR.length();
        if (d < 1e-6F) DIR.set(0, 0, -1); else DIR.div(d);
        float reach = Math.clamp(d, Math.max(Math.abs(l1 - l2) + 1e-4F, (l1 + l2) * minReach),
                (l1 + l2) * MAX_REACH);
        if (reach != d) shoulder.set(wrist).fma(-reach, DIR);
        float along = (l1 * l1 - l2 * l2 + reach * reach) / (2 * reach);
        float bend = (float) Math.sqrt(Math.max(l1 * l1 - along * along, 0));
        PERP.set(pole).fma(-pole.dot(DIR), DIR);
        float poleLength = PERP.length();
        if (poleLength > 1e-6F) PERP.mul(POLE_BIAS / poleLength);
        if (hand != null) {
            hand.transform(T.set(ARM_AXIS)).mul(-l2).add(wrist).sub(shoulder);
            PERP.add(T.fma(-T.dot(DIR), DIR).div(l1));
        }
        if (PERP.lengthSquared() < 1e-10F) PERP.set(DIR.y, -DIR.x, 0);
        PERP.normalize();
        elbow.set(shoulder).fma(along, DIR).fma(bend, PERP);
        FOREARM.set(wrist).sub(elbow).normalize();
        UPPER.set(elbow).sub(shoulder).normalize();
        if (hand != null) {
            LOWER_Q.set(hand).premul(Q.rotationTo(hand.transform(T.set(ARM_AXIS)), FOREARM));
            UPPER_Q.set(LOWER_Q).premul(Q.rotationTo(FOREARM, UPPER));
        } else {
            UPPER_Q.set(REST).premul(Q.rotationTo(REST.transform(T.set(ARM_AXIS)), UPPER));
            LOWER_Q.set(UPPER_Q).premul(Q.rotationTo(UPPER, FOREARM));
        }
        upper.translation(shoulder).rotate(UPPER_Q);
        lower.translation(elbow).rotate(LOWER_Q);
    }
}
