package com.wf.mineassault.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

class ReplayContextTest {
    /** No Flashback on the class path: nothing is a replay, nothing is skipped, nothing throws. */
    @Test
    void withoutFlashbackNothingIsAReplay() {
        assertFalse(ReplayContext.active());
        assertFalse(ReplayContext.exporting());
        assertFalse(ReplayContext.skipping());
    }
}
