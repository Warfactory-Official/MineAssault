package com.wf.mineassault.pack.def;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** Gun display transforms as matrices: the drawn third-person gun and the server's hand chain apply these. */
public final class HeldPose {
    /** Blocks per display transform unit. */
    public static final float MW_UNIT = 0.1F;

    /**
     * Held draw + rig over real size ({@code display.thirdPerson} scale): player model limbs / head ~2x human
     * thickness, real-size guns read as toys (user 2026-12-05). 1.15 = user's half of the earlier 1.3.
     */
    public static final float THIRD_PERSON_SCALE = 1.15F;

    private HeldPose() {
    }

    /**
     * {@code m} (item frame {@code ItemInHandLayer} leaves) -> gun model frame: the layer's
     * {@code Rx(-90) Ry(180) T(+-1/16, 0.125, -0.625)} undone, then {@code t} ({@code display.thirdPerson}) x {@link #THIRD_PERSON_SCALE}.
     */
    public static Matrix4f thirdPerson(@Nullable Transform t, boolean left, Matrix4f m) {
        return display(t, arm(left, m)).scale(THIRD_PERSON_SCALE);
    }

    /** {@code m} (item frame) -> arm part frame. */
    public static Matrix4f arm(boolean left, Matrix4f m) {
        return m.translate((left ? 1 : -1) / 16F, -0.125F, 0.625F).rotateY((float) -Math.PI).rotateX((float) (Math.PI / 2));
    }

    /** {@code m} x display transform {@code t} (null => unit scale only). */
    public static Matrix4f display(@Nullable Transform t, Matrix4f m) {
        if (t == null) {
            return m.scale(MW_UNIT);
        }
        return m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(MW_UNIT * t.scale().x(), MW_UNIT * t.scale().y(), MW_UNIT * t.scale().z())
                .rotateY((float) Math.toRadians(-t.rotate().y()))
                .rotateX((float) Math.toRadians(-t.rotate().x()))
                .rotateZ((float) Math.toRadians(-t.rotate().z()));
    }
}
