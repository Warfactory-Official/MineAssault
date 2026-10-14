package com.wf.mineassault.stance;

import com.norwood.ahf.stance.Posture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StanceLadderTest {
    /** Every standing / kneeling / prone level once, in posture order; DOWNED off the ladder. */
    @Test
    void ladderCoversEveryLevelInOrder() {
        int rung = StanceLadder.TOP;
        for (Posture p : new Posture[]{Posture.STAND, Posture.KNEEL, Posture.PRONE}) {
            for (int level = p.maxLevel(); level >= p.minLevel(); level--) {
                assertEquals(rung, StanceLadder.rung(p, level), p + " " + level);
                assertEquals(p, StanceLadder.posture(rung));
                assertEquals(level, StanceLadder.level(rung));
                rung++;
            }
        }
        assertEquals(StanceLadder.BOTTOM + 1, rung);
        assertEquals(-1, StanceLadder.rung(Posture.DOWNED, 0));
    }

    @Test
    void pressesClampAndStepOneRung() {
        assertEquals(StanceLadder.BOTTOM, StanceLadder.target(StanceLadder.BOTTOM, 1));
        assertEquals(StanceLadder.TOP, StanceLadder.target(StanceLadder.TOP, -1));
        assertEquals(3, StanceLadder.next(2, 7));
        assertEquals(6, StanceLadder.next(7, 0));
        assertEquals(4, StanceLadder.next(4, 4));
    }
}
