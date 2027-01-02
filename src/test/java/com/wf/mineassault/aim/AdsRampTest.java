package com.wf.mineassault.aim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdsRampTest {
    @Test
    void heavierAndLongerIsSlower() {
        assertEquals(AdsRamp.BASE + AdsRamp.PER_KG * 4, AdsRamp.handling(4, 0.8F), 1e-6F, "short: weight only");
        assertTrue(AdsRamp.handling(14, 0.8F) > 1.8F * AdsRamp.handling(4, 0.8F));
        assertTrue(AdsRamp.handling(4, 1.25F) > AdsRamp.handling(4, 0.9F));
    }
}
