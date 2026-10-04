package com.wf.mineassault.client.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArmCropCorrectionTest {
    @Test
    void findsContinuousMinimumInsteadOfReturningCentimetreSteps() {
        float first = ArmCropCorrection.required(1.2F, correction -> correction < 0.23741);
        float second = ArmCropCorrection.required(1.2F, correction -> correction < 0.23753);

        assertEquals(0.23741F, first, 2e-5F);
        assertEquals(0.23753F, second, 2e-5F);
        assertEquals(0.00012F, second - first, 3e-5F);
    }

    @Test
    void skipsSearchWhenBothArmEndsAlreadyClipAndCapsImpossibleCases() {
        assertEquals(0, ArmCropCorrection.required(1.2F, correction -> false), 0);
        assertEquals(1.2F, ArmCropCorrection.required(1.2F, correction -> true), 0);
    }

    @Test
    void cropCorrectionMovesInImmediatelyAndEasesOut() {
        ArmCropSmoother smoother = new ArmCropSmoother();
        long start = 1_000_000_000L;

        assertEquals(0.2F, smoother.update(0.2F, start), 1e-6F);
        assertEquals(0.4F, smoother.update(0.4F, start + 16_000_000L), 1e-6F);
        float released = smoother.update(0, start + 71_000_000L);

        assertEquals(0.4F * (float) Math.exp(-1), released, 1e-5F);
        assertTrue(released > 0, "release keeps the arms cropped while correction eases away");
    }
}
