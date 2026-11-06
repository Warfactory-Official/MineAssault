package com.wf.mineassault.soldier;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BotMedicalTest {
    @Test void disabledHandsRequestHelpWithoutPretendingTheSoldierIsUnconscious() {
        var arms = new BotMedical.Condition(false, true, false, false, 1, 0, 0.2f);
        assertFalse(arms.downed());
        assertTrue(arms.needsHelp());
        assertFalse(arms.critical());
    }

    @Test void aDownedCasualtyHasPriorityOverAMobileWoundedSoldier() {
        var arms = new BotMedical.Condition(false, true, false, false, 1, 0, 0.2f);
        var down = new BotMedical.Condition(true, true, false, true, 0.68, 0.3, 0.4f);
        assertTrue(down.urgency() > arms.urgency());
        assertTrue(down.critical());
        assertFalse(BotMedical.Condition.HEALTHY.needsHelp());
    }
}
