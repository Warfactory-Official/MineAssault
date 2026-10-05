package com.wf.mineassault.client.view;

import com.wf.mineassault.aim.Deadzone;
import org.joml.Vector2f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TurnInertiaTest {
    @Test
    void turnSpeedCreatesOpposingLagAndCombinedAngleIsCapped() {
        TurnInertia inertia = new TurnInertia();
        Vector2f lag = new Vector2f();
        inertia.recordTurn(90, 90, 1_000_000_000L);
        inertia.sample(1, 1, 1_016_666_667L, lag);

        assertTrue(lag.x < 0);
        assertTrue(lag.y > 0);
        assertTrue(lag.length() <= TurnInertia.MAX_LAG_DEG);
    }

    @Test
    void inputStillDrivesInertiaWhenDeadzoneKeepsTheCameraStill() {
        TurnInertia inertia = new TurnInertia();
        Vector2f lag = new Vector2f();
        float[] weaponOffset = new float[2];
        float[] cameraDelta = new float[2];
        long start = 1_500_000_000L;
        Deadzone.move(weaponOffset, 0.5F, 0, 5, cameraDelta);
        assertEquals(0, cameraDelta[0]);
        // The raw input is sampled independently of Deadzone's zero camera delta.
        inertia.recordTurn(0.5F, 0, start);
        inertia.sample(0.16F, 0.16F, start + 16_666_667L, lag);
        assertTrue(lag.x < 0);
    }

    @Test
    void greaterInertiaProducesMoreLagAtEqualTurnSpeed() {
        TurnInertia light = new TurnInertia();
        TurnInertia heavy = new TurnInertia();
        Vector2f lightLag = new Vector2f();
        Vector2f heavyLag = new Vector2f();
        long start = 2_000_000_000L;
        light.recordTurn(0, 3, start);
        heavy.recordTurn(0, 3, start);
        light.sample(0.04F, 0.04F, start + 16_666_667L, lightLag);
        heavy.sample(0.64F, 0.04F, start + 16_666_667L, heavyLag);

        assertTrue(heavyLag.y > lightLag.y);
    }

    @Test
    void lagIsContinuousAcrossSamples() {
        TurnInertia inertia = new TurnInertia();
        Vector2f a = new Vector2f(), b = new Vector2f();
        inertia.recordTurn(12, -8, 3_000_000_000L);
        inertia.sample(0.4F, 0.4F, 3_016_666_667L, a);
        inertia.sample(0.4F, 0.4F, 3_033_333_334L, b);

        assertTrue(a.length() > 0.1F && b.length() > 0.5F * a.length(), a + " -> " + b);
    }
}
