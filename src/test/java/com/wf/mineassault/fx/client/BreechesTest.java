package com.wf.mineassault.fx.client;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BreechesTest {
    static final ResourceLocation A = ResourceLocation.parse("wflib:9x33r/ball");
    static final ResourceLocation B = ResourceLocation.parse("wflib:9x33r/ap");
    static final ResourceLocation C = ResourceLocation.parse("wflib:9x33r/c");
    static final Breeches.Key GUN = new Breeches.Key(1, ResourceLocation.parse("x:revolver"), 7);
    static final Breeches.Key TWIN = new Breeches.Key(1, ResourceLocation.parse("x:revolver"), 8);

    @Test
    void cylinderDumpsItsOwnVariantsNewestFirstOnce() {
        Breeches b = new Breeches();
        b.shot(GUN, A, true);
        b.shot(GUN, B, true);
        assertEquals(B, b.fired(GUN, 0));
        assertEquals(A, b.fired(GUN, 1));
        assertTrue(b.holding(GUN));
        assertEquals(List.of(B, A), b.release(GUN, true, 2, () -> C));
        assertTrue(b.released(GUN));
        assertEquals(List.of(), b.release(GUN, true, 2, () -> C), "a second step of the same load");
        assertEquals(B, b.fired(GUN, 0), "still drawn until the cases hide");
        b.shot(GUN, C, true);
        assertEquals(List.of(C), b.release(GUN, true, 1, () -> A), "dumped cases forgotten");
    }

    @Test
    void unseenShotsArePaddedAndRelogStillEjects() {
        Breeches b = new Breeches();
        assertEquals(List.of(C, C, C), b.release(GUN, true, 3, () -> C), "nothing seen");
        b = new Breeches();
        b.shot(GUN, A, true);
        assertEquals(List.of(A, A, A), b.release(GUN, true, 3, () -> C), "padded with the newest");
        b = new Breeches();
        assertEquals(List.of(C), b.release(GUN, false, 1, () -> C), "bolt gun picked up spent");
        b = new Breeches();
        assertEquals(List.of(), b.release(GUN, false, 0, () -> C), "empty chamber, nothing seen");
        assertEquals(List.of(), b.release(GUN, true, 0, () -> C));
    }

    @Test
    void anIdenticalGunKeepsItsOwnBreech() {
        Breeches b = new Breeches();
        b.shot(GUN, A, true);
        assertEquals(List.of(A), b.release(GUN, true, 1, () -> C));
        assertEquals(List.of(C, C), b.release(TWIN, true, 2, () -> C), "a second revolver holding empties");
        b.shot(GUN, A, false);
        assertEquals(List.of(A), b.release(GUN, false, 1, () -> C));
        assertFalse(b.released(new Breeches.Key(1, GUN.weapon(), 9)), "a third, uncycled bolt rifle");
    }

    @Test
    void manualKeepsOneAndCancelPutsItBack() {
        Breeches b = new Breeches();
        b.shot(GUN, A, false);
        b.shot(GUN, B, false);
        assertEquals(List.of(B), b.release(GUN, false, 1, () -> C));
        b.cancel(GUN);
        assertTrue(b.holding(GUN));
        assertEquals(List.of(B), b.release(GUN, false, 1, () -> C));
        assertEquals(List.of(), b.release(GUN, false, 1, () -> C), "cycle after a load already opened it");
    }

    /** Takedown: the main hand already holds the next gun; the drawn one's serial still finds its case. */
    @Test
    void theDrawnGunsSerialFindsItsFiredCase() {
        ResourceLocation weapon = ResourceLocation.parse("x:putaway"), ball = ResourceLocation.parse("x:ball");
        MuzzleFx.BREECHES.shot(new Breeches.Key(5, weapon, 11), ball, false);
        assertEquals(ball, MuzzleFx.fired(5, weapon, 11, 0));
        assertNull(MuzzleFx.fired(5, weapon, 12, 0), "an identical gun taken out");
        assertFalse(MuzzleFx.gone(5, weapon, 11));
        MuzzleFx.BREECHES.release(new Breeches.Key(5, weapon, 11), false, 1, () -> null);
        assertTrue(MuzzleFx.gone(5, weapon, 11));
        assertFalse(MuzzleFx.gone(5, weapon, 12));
    }
}
