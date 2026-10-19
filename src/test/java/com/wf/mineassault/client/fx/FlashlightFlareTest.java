package com.wf.mineassault.client.fx;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlashlightFlareTest {
    private static Vector3f at(double deg) {
        double r = Math.toRadians(deg);
        return new Vector3f((float) Math.sin(r), 0, (float) Math.cos(r));
    }

    @Test
    void lookingDownTheBeamIsFull() {
        assertEquals(1.0F, FlashlightFlare.visibility(at(0), at(0), 6, 22), 1e-4);
        assertEquals(1.0F, FlashlightFlare.visibility(at(0), at(5), 6, 22), 1e-4, "inside the inner cone");
    }

    @Test
    void theFlareFadesOutAcrossTheConeAndIsGoneBehindTheLamp() {
        float inner = FlashlightFlare.visibility(at(0), at(6), 6, 22);
        float edge = FlashlightFlare.visibility(at(0), at(22), 6, 22);
        float slack = FlashlightFlare.visibility(at(0), at(33), 6, 22);
        assertTrue(inner > edge && edge > slack, inner + " " + edge + " " + slack);
        assertTrue(edge > 0.05F, "the bulb's halo reaches past the beam edge: " + edge);
        assertEquals(0.0F, FlashlightFlare.visibility(at(0), at(40), 6, 22), 1e-4);
        assertEquals(0.0F, FlashlightFlare.visibility(at(0), at(180), 6, 22), 1e-4, "seen from behind the lamp");
    }

    @Test
    void aWideConeCapsItsSlack() {
        assertEquals(0.0F, FlashlightFlare.visibility(at(0), at(100), 30, 80), 1e-4);
    }

    @Test
    void distanceFadeHoldsToRangeAndEndsPastIt() {
        assertEquals(1.0F, FlashlightFlare.distanceFade(10, 48), 1e-4);
        assertEquals(1.0F, FlashlightFlare.distanceFade(48, 48), 1e-4);
        assertTrue(FlashlightFlare.distanceFade(100, 48) < 1.0F);
        assertEquals(0.0F, FlashlightFlare.distanceFade(48 * 2.5F, 48), 1e-4);
    }

    @Test
    void sizesGrowWithDistanceWithinTheirClamps() {
        float near = FlashlightFlare.size(2, FlashlightFlare.HALO_RAD, FlashlightFlare.HALO_MIN, FlashlightFlare.HALO_MAX);
        float far = FlashlightFlare.size(30, FlashlightFlare.HALO_RAD, FlashlightFlare.HALO_MIN, FlashlightFlare.HALO_MAX);
        assertEquals(FlashlightFlare.HALO_MIN, near, "a lamp in your face is not a screen-filling disc");
        assertTrue(far > near);
        assertEquals(FlashlightFlare.HALO_MAX, FlashlightFlare.size(500, FlashlightFlare.HALO_RAD,
                FlashlightFlare.HALO_MIN, FlashlightFlare.HALO_MAX));
    }
}
