package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GunDef.Segment;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnclippedTest {
    private static Set<String> shared(Object... kv) {
        Map<String, List<Segment>> refs = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            @SuppressWarnings("unchecked") List<Segment> segs = (List<Segment>) kv[i + 1];
            refs.put((String) kv[i], segs);
        }
        return Validator.sharedTimelines(refs);
    }

    @Test
    void perActionClipsAreClean() {
        assertEquals(Set.of(), shared(
                "draw", List.of(new Segment("draw", 0, 0.05F, 1), new Segment("draw", 0.05F, 0.35F, 1)),
                "fire", List.of(new Segment("fire", 0, 0.7F, 1))));
    }

    @Test
    void identicalWindowsMayShareAClip() {
        List<Segment> reload = List.of(new Segment("reloadTactical", 0, 2, 1));
        assertEquals(Set.of(), shared("reloadTactical", reload, "reloadEmpty", reload));
        assertEquals(Set.of(), shared("draw", List.of(new Segment("draw", 0, 1, 1)),
                "takedown", List.of(new Segment("draw", 0, 1, 1.5F, true))));
    }

    @Test
    void starAndSharedTimelinesWarn() {
        assertEquals(Set.of("draw"), shared("draw", List.of(new Segment("*", 0, 1, 1))));
        assertEquals(Set.of("draw", "fire"), shared(
                "draw", List.of(new Segment("main", 0, 1, 1)),
                "fire", List.of(new Segment("main", 2, 3, 1))));
    }
}
