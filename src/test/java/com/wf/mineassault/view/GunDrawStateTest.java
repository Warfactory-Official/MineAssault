package com.wf.mineassault.view;

import com.wf.mineassault.pack.def.GunAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GunDrawStateTest {
    @Test
    void heldRoundNodeCarriesIncomingRound() {
        assertEquals(3, GunDrawState.shownRounds(3, true, true));
        assertEquals(4, GunDrawState.shownRounds(3, true, false));
        assertEquals(3, GunDrawState.shownRounds(3, false, false));
    }

    @Test
    void loadingNeedsNoMagRoomAndLoadAction() {
        assertTrue(GunDrawState.loading(false, 2, 5, GunAction.LOAD_LOOP));
        assertTrue(GunDrawState.loading(false, 0, 5, GunAction.LOAD_START));
        assertFalse(GunDrawState.loading(true, 2, 5, GunAction.LOAD_LOOP));
        assertFalse(GunDrawState.loading(false, 5, 5, GunAction.LOAD_LOOP));
        assertFalse(GunDrawState.loading(false, 2, 5, GunAction.IDLE));
        assertFalse(GunDrawState.loading(false, 2, 5, null));
    }

    @Test
    void droppingSwapGatedByViewer() {
        assertTrue(GunDrawState.dropping(true, false, false, true, true, true, true));
        assertFalse(GunDrawState.dropping(false, true, false, true, true, true, true));
        assertTrue(GunDrawState.dropping(false, true, true, true, true, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, false, true, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, false, true, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, true, false, true));
        assertFalse(GunDrawState.dropping(true, false, false, true, true, true, false));
    }
}
