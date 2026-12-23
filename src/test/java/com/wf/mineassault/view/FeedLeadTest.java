package com.wf.mineassault.view;

import com.wf.mineassault.gun.CylinderTest;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static com.wf.mineassault.view.GunDrawStateTest.BALL;
import static com.wf.mineassault.view.GunDrawStateTest.internal;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FeedLeadTest {
    private static final GunDrawState.Rounds NEXT = (w, s) -> BALL;
    @TempDir
    Path dir;
    private GunDef gun;
    private final FeedLead lead = new FeedLead();

    @BeforeEach
    void revolver() throws IOException {
        gun = CylinderTest.revolver(dir);
    }

    private int shown(int synced, GunAction a, float elapsed) {
        return lead.step(gun, internal(gun, synced), a, elapsed, false, 0, NEXT).internal().total();
    }

    @Test
    void finishedLoopSeatsItsRoundBeforeTheSync() {
        assertEquals(1, shown(1, GunAction.LOAD_START, 0.9F));
        assertEquals(1, shown(1, GunAction.LOAD_LOOP, 0));
        assertEquals(1, shown(1, GunAction.LOAD_LOOP, 0.8F));
        assertEquals(2, shown(1, GunAction.LOAD_LOOP, 0.01F));
        assertEquals(2, shown(2, GunAction.LOAD_LOOP, 0.2F), "synced: not counted twice");
        assertEquals(3, shown(2, GunAction.LOAD_END, 0));
        assertEquals(3, shown(3, GunAction.LOAD_END, 0.2F));
        assertEquals(3, shown(3, null, 0));
    }

    @Test
    void lateSyncsAddUpAndStopAtCapacity() {
        int cap = GunLogic.internalFree(gun, internal(gun, 0));
        shown(0, GunAction.LOAD_LOOP, 0);
        for (int i = 1; i <= cap + 1; i++) {
            shown(0, GunAction.LOAD_LOOP, 0.8F);
            assertEquals(Math.min(i, cap), shown(0, GunAction.LOAD_LOOP, 0));
        }
    }

    @Test
    void cancelledLoopSeatsNothing() {
        shown(0, GunAction.LOAD_LOOP, 0);
        shown(0, GunAction.LOAD_LOOP, 0.4F);
        assertEquals(0, shown(0, null, 0));
        assertEquals(0, shown(0, GunAction.LOAD_LOOP, 0));
    }

    private int unloading(int synced, GunAction a, boolean dumps, float clock) {
        return lead.step(gun, internal(gun, synced), a, 0.7F, dumps, clock, NEXT).internal().total();
    }

    @Test
    void dumpedCylinderStaysEmptyUntilTheSync() {
        assertEquals(4, unloading(4, GunAction.UNLOAD, true, 1), "drum keeps its turn while the clip runs");
        assertEquals(0, unloading(4, null, false, 1.1F));
        assertEquals(0, unloading(0, null, false, 1.2F));
        assertEquals(2, unloading(2, null, false, 1.3F));
    }

    @Test
    void refusedUnloadShowsTheRoundsAgain() {
        unloading(4, GunAction.UNLOAD, true, 1);
        assertEquals(0, unloading(4, null, false, 1.5F));
        assertEquals(4, unloading(4, null, false, 1.01F + FeedLead.HOLD_S));
    }
}
