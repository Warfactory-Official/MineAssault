package com.wf.mineassault.client.view;

import java.util.function.DoublePredicate;

/** Finds the smallest continuous view-depth shift that clips both rendered arm endpoints. */
final class ArmCropCorrection {
    static final float MAX_METRES = 1.2F;
    private static final int BRACKET_STEPS = 120;
    private static final int BISECTION_STEPS = 16;

    private ArmCropCorrection() { }

    static float required(float maximum, DoublePredicate anyArmEndVisible) {
        if (!(maximum > 0) || !anyArmEndVisible.test(0)) return 0;

        float lowerVisible = 0;
        float upperHidden = maximum;
        boolean bracketed = false;
        for (int step = 1; step <= BRACKET_STEPS; step++) {
            float candidate = maximum * step / BRACKET_STEPS;
            if (!anyArmEndVisible.test(candidate)) {
                upperHidden = candidate;
                bracketed = true;
                break;
            }
            lowerVisible = candidate;
        }
        if (!bracketed) return maximum;

        for (int step = 0; step < BISECTION_STEPS; step++) {
            float midpoint = (lowerVisible + upperHidden) * 0.5F;
            if (anyArmEndVisible.test(midpoint)) lowerVisible = midpoint;
            else upperHidden = midpoint;
        }
        return upperHidden;
    }
}
