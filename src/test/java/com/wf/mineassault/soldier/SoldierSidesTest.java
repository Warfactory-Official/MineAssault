package com.wf.mineassault.soldier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoldierSidesTest {
    @Test
    void sidesHaveOwnTeamsAndOnlyEnemiesHuntPeople() {
        assertEquals("friendly", SoldierSides.Side.FRIENDLY.team);
        assertEquals("enemy", SoldierSides.Side.ENEMY.team);
        assertFalse(SoldierSides.Side.FRIENDLY.huntsPlayers());
        assertTrue(SoldierSides.Side.ENEMY.huntsPlayers());
        assertTrue(SoldierSides.Side.FRIENDLY.prefix.length() + 4 <= 16 && SoldierSides.Side.ENEMY.prefix.length() + 4 <= 16,
                "profile names are 16 characters at most");
    }
}
