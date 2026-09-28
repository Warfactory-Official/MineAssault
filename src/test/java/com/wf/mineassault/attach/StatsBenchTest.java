package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Stats;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.wf.mineassault.attach.FitTest.at;
import static com.wf.mineassault.attach.FitTest.state;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatsBenchTest {
    /** Five fitted (piggyback, canted, magnifier, suppressor): per-shot / per-tick cost of the tree walk. */
    @Test
    void bench() {
        GunState s = state(Map.of(Slot.SIGHT, at("optic", 0, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))),
                Slot.MAGNIFIER, at("magnifier", 6, Map.of()),
                Slot.MOUNT, at("offset_mount", 12, Map.of(Slot.SIGHT, at("rmr", 0, Map.of()))),
                Slot.BARREL, at("suppressor", 0, Map.of())));
        float sink = 0;
        for (int i = 0; i < 2_000_000; i++) {
            sink += Stats.eval(s, AttachmentDef.Stat.values()[i % 3], 1);
        }
        int n = 5_000_000;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sink += Stats.eval(s, AttachmentDef.Stat.values()[i % 3], 1);
        }
        double ns = (double) (System.nanoTime() - t0) / n;
        System.out.printf("Stats.eval, 6 fitted: %.1f ns/call (%s)%n", ns, sink);
        assertTrue(ns < 2000, ns + " ns");
    }
}
