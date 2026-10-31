package com.wf.mineassault.gun;

import com.wf.wflib.magazine.api.MagContents;

import com.wf.mineassault.pack.def.GunDef;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static com.wf.mineassault.gun.GunLogicTest.MAG;
import static com.wf.mineassault.gun.GunLogicTest.gun;
import static com.wf.mineassault.gun.Feeds.BALL;
import static com.wf.mineassault.gun.Feeds.mag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Coupled magazines: the fed half (reserve below it), dry half => reloadQuick. */
class MagRefTest {
    @Test
    void reserveIsEveryHalfBelowTheTopOneHoldingRounds() {
        assertEquals(30, MagRef.reserve(60, 30, 2));
        assertEquals(30, MagRef.reserve(45, 30, 2), "top half partly spent");
        assertEquals(0, MagRef.reserve(30, 30, 2), "top half dry => the lower one feeds");
        assertEquals(0, MagRef.reserve(12, 30, 2));
        assertEquals(60, MagRef.reserve(61, 30, 3));
        assertEquals(0, MagRef.reserve(0, 30, 2));
        assertEquals(0, MagRef.reserve(25, 30, 1), "uncoupled: no reserve");
    }

    @Test
    void firesTheFedHalfOnlyThenFlips() {
        GunDef rifle = gun("matestg:rifle");
        GunState s = new GunState(Optional.of(new MagRef(MAG, mag(1, BALL, 4), 2)), MagContents.EMPTY,
                Optional.empty(), Bolt.READY, rifle.fireModes().getFirst(), Map.of());
        s = GunLogic.chamberIfEmpty(rifle, s);
        assertEquals(1, s.mag().orElseThrow().live());
        assertEquals(2, GunLogic.roundsLeft(rifle, s), "reserve not counted");
        s = GunLogic.consume(rifle, s).after();
        s = GunLogic.consume(rifle, s).after();
        assertNull(GunLogic.consume(rifle, s), "fed half + chamber spent, reserve left");
        assertEquals(0, GunLogic.roundsLeft(rifle, s), "dry at the half boundary => last shot fired");
        assertEquals(2, s.mag().orElseThrow().contents().total());
        assertTrue(s.mag().orElseThrow().flippable());
        assertTrue(GunLogic.quick(rifle, s));
        assertFalse(GunLogic.tactical(rifle, s), "nothing chambered => empty variants");
    }

    @Test
    void uncoupledNeverFlips() {
        MagRef m = new MagRef(MAG, MagContents.EMPTY);
        assertFalse(m.flippable());
        assertFalse(new MagRef(MAG, mag(1, BALL, 3)).flippable());
    }
}
