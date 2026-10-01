package com.wf.mineassault.anim;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Seating relationship between independently authored models. Frames use the same model units. */
public final class SemanticMount {
    private SemanticMount() {
    }

    public static boolean canSeat(@Nullable SemanticRig gun, @Nullable SemanticRig magazine) {
        return gun != null && magazine != null && gun.has(RigRole.MAG_SOCKET) && magazine.has(RigRole.MOUNT);
    }

    /** Magazine model -> gun model: {@code gunSocket × inverse(magazineMount)}. */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, Matrix4f out) {
        return seat(gunSocket, magazineMount, out, new Matrix4f());
    }

    /** Allocation-free render path; {@code inverseScratch} must be distinct from {@code out}. */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, Matrix4f out,
                                Matrix4f inverseScratch) {
        magazineMount.invertAffine(inverseScratch);
        return out.set(gunSocket).mul(inverseScratch);
    }
}
