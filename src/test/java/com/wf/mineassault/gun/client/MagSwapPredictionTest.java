package com.wf.mineassault.gun.client;

import com.wf.mineassault.gun.MagRef;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MagSwapPredictionTest {
    private static final MagRef A = new MagRef(null, null, 0);
    private static final MagRef B = new MagRef(null, null, 1);

    @Test
    void swapPendingUntilHostMagChanges() {
        MagSwapPrediction m = new MagSwapPrediction();
        m.swap(A, false, 1F);
        assertTrue(m.swapPending());
        m.tick(A, true, 1.5F, 10);
        assertTrue(m.swapPending());
        m.tick(B, true, 1.6F, 10);
        assertFalse(m.swapPending());
    }

    @Test
    void reloadingExtendsDeadlineByRttPlusSlack() {
        MagSwapPrediction m = new MagSwapPrediction();
        m.swap(A, false, 0F);
        m.tick(A, true, 1F, 10);
        m.tick(A, false, 1F + 12 / 20F - 0.001F, 10);
        assertTrue(m.swapPending());
        m.tick(A, false, 1F + 12 / 20F + 0.001F, 10);
        assertFalse(m.swapPending());
    }

    @Test
    void notReloadingPastStartExpires() {
        MagSwapPrediction m = new MagSwapPrediction();
        m.swap(A, false, 1F);
        m.tick(A, false, 1F, 10);
        assertTrue(m.swapPending());
        m.tick(A, false, 1.01F, 10);
        assertFalse(m.swapPending());
    }

    @Test
    void underbarrelSwapNotPendingAndClearsUnload() {
        MagSwapPrediction m = new MagSwapPrediction();
        m.unload(true);
        m.swap(A, true, 0F);
        assertFalse(m.swapPending());
        assertFalse(m.unloadPending());
    }

    @Test
    void cancelClearsSwapKeepsUnload() {
        MagSwapPrediction m = new MagSwapPrediction();
        m.swap(A, false, 0F);
        m.unload(true);
        m.cancelSwap();
        assertFalse(m.swapPending());
        assertTrue(m.unloadPending());
    }
}
