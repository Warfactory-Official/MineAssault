package com.wf.mineassault.gun.client;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import com.wf.mineassault.view.PackItemAppearance;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Lying flat: thinnest axis vertical, bottom on y 0, centred on x/z; extents kept. */
class DroppedGearTest {
    static void check(float[] box, float thin, float longA, float longB) {
        float[] out = PackItemAppearance.box(DroppedGearRenderer.lie(box, new Matrix4f()), box);
        assertEquals(0, out[1], 1e-6, "bottom on the ground");
        assertEquals(thin, out[4] - out[1], 1e-6, "thinnest extent vertical");
        assertEquals(0, out[0] + out[3], 1e-6, "centred x");
        assertEquals(0, out[2] + out[5], 1e-6, "centred z");
        float a = out[3] - out[0], b = out[5] - out[2];
        assertEquals(Math.max(longA, longB), Math.max(a, b), 1e-6);
        assertEquals(Math.min(longA, longB), Math.min(a, b), 1e-6);
    }

    @Test
    void gunLiesOnItsSide() {
        check(new float[]{-0.05F, 1, 2, 0.05F, 1.3F, 3}, 0.1F, 0.3F, 1);
    }

    @Test
    void spriteLiesFlat() {
        check(new float[]{-0.25F, -0.1F, -0.02F, 0.25F, 0.4F, 0.02F}, 0.04F, 0.5F, 0.5F);
    }

    @Test
    void flatAlreadyStaysFlat() {
        check(new float[]{3, 5, 3, 4, 5.2F, 7}, 0.2F, 1, 4);
    }
}
