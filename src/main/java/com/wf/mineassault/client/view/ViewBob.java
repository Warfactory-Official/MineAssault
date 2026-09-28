package com.wf.mineassault.client.view;

import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Hand pass: vanilla {@code bobView} removed, own walk sway instead (view space). {@code walk}, {@code bob}:
 * interpolated player fields. {@code bob} saturates at 0.1 walking == sprinting => sprint from the pose weight.
 */
final class ViewBob {
    /** Sway weight under a non-fire action clip. */
    static final float ACTION_WEIGHT = 0.2F;
    /** Action weight time constant, s. */
    static final float TAU_S = 0.12F;
    static final float X = 0.02F, Y = 0.008F, ROLL = 0.2F, PITCH = 0.15F;
    static final float SPRINT_X = 0.8F, SPRINT_Y = 1.5F, SPRINT_YAW = 0.6F;

    private ViewBob() {
    }

    /** {@code bobView(walk, bob) * unbob(walk, bob) == I}. */
    static Matrix4f unbob(float walk, float bob, Matrix4f m) {
        float w = -walk * Mth.PI;
        return m.rotateX(ViewmodelMath.rad(-Math.abs(Mth.cos(w - 0.2F) * bob) * 5))
                .rotateZ(ViewmodelMath.rad(-Mth.sin(w) * bob * 3))
                .translate(-Mth.sin(w) * bob * 0.5F, Math.abs(Mth.cos(w) * bob), 0);
    }

    /** Sway scale [0, 1]; 0 at full ADS or bob option off. */
    static float amplitude(boolean bobView, float bob, float ads, float action) {
        return bobView ? Math.min(bob * 10, 1) * (1 - ads) * action : 0;
    }

    static float actionTarget(@Nullable GunAction a) {
        return a == null || GunAnimator.firing(a) ? 1 : ACTION_WEIGHT;
    }

    static float approach(float cur, float target, float dt) {
        return target + (cur - target) * (float) Math.exp(-dt / TAU_S);
    }

    /** Lateral at step rate, vertical figure-eight at twice it: smooth, mean zero. */
    static Matrix4f sway(float walk, float amp, float sprint, Matrix4f m) {
        if (amp <= 0) {
            return m;
        }
        float ph = walk * Mth.PI;
        float s = Mth.sin(ph) * amp;
        float c = Mth.cos(2 * ph) * amp;
        return m.translate(s * X * (1 + SPRINT_X * sprint), c * Y * (1 + SPRINT_Y * sprint), 0)
                .rotateZ(ViewmodelMath.rad(s * ROLL))
                .rotateX(ViewmodelMath.rad(c * PITCH))
                .rotateY(ViewmodelMath.rad(s * SPRINT_YAW * sprint));
    }
}
