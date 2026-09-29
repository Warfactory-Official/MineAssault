package com.wf.mineassault.client.view;

import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * Walk sway on top of vanilla {@code bobView} (world + hand share it): translation only (barrel direction kept),
 * view space, m. {@code walk}, {@code bob}: interpolated player fields. {@code bob} saturates at 0.1 walking ==
 * sprinting => sprint from the pose weight.
 */
final class ViewBob {
    /** Sway weight under a non-fire action clip. */
    static final float ACTION_WEIGHT = 0.2F;
    /** Action weight time constant, s. */
    static final float TAU_S = 0.12F;
    static final float X = 0.012F, Y = 0.006F;
    static final float SPRINT_X = 0.8F, SPRINT_Y = 1.5F;

    private ViewBob() {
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
    static Vector3f sway(float walk, float amp, float sprint, Vector3f out) {
        if (amp <= 0) {
            return out.zero();
        }
        float ph = walk * Mth.PI;
        return out.set(Mth.sin(ph) * amp * X * (1 + SPRINT_X * sprint), Mth.cos(2 * ph) * amp * Y * (1 + SPRINT_Y * sprint),
                0);
    }
}
