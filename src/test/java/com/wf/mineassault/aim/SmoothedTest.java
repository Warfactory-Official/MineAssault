package com.wf.mineassault.aim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SmoothedTest {
    @Test
    void stepApproachesWithoutOvershootAndKeepsHistory() {
        Smoothed s = new Smoothed();
        s.step(1, 0.4F);
        s.step(1, 0.4F);
        s.step(1, 0.4F);
        assertEquals(1F, s.v());
        assertEquals(0.8F, s.o(), 1e-6F);
        assertEquals(0.4F, s.oo(), 1e-6F);
        assertEquals(0.9F, s.lerp(0.5F), 1e-6F);
    }

    @Test
    void stepDownwards() {
        Smoothed s = new Smoothed().set(1);
        s.step(0, 0.75F);
        s.step(0, 0.75F);
        assertEquals(0F, s.v());
        assertEquals(0.25F, s.o(), 1e-6F);
    }

    @Test
    void setClearsHistory() {
        Smoothed s = new Smoothed();
        s.step(1, 1);
        s.set(0.5F);
        assertEquals(0.5F, s.o());
        assertEquals(0.5F, s.oo());
    }

    @Test
    void shiftThenAddKeepsPreviousTick() {
        Smoothed s = new Smoothed().set(2);
        s.shift().add(0.5F);
        assertEquals(2.5F, s.v());
        assertEquals(2F, s.o());
        assertEquals(2.25F, s.lerp(0.5F), 1e-6F);
    }

    @Test
    void putIsStepWithoutRamp() {
        Smoothed s = new Smoothed();
        s.put(3);
        assertEquals(3F, s.v());
        assertEquals(0F, s.o());
    }
}
