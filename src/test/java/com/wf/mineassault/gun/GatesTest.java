package com.wf.mineassault.gun;

import com.wf.mineassault.gun.Gates.Activity;
import com.wf.mineassault.gun.Gates.Refusal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.wf.mineassault.gun.Gates.Refusal.BLOCKED;
import static com.wf.mineassault.gun.Gates.Refusal.INACTIVE;
import static com.wf.mineassault.gun.Gates.Refusal.OTHERS;
import static com.wf.mineassault.gun.Gates.Refusal.OWN_ACTION;
import static com.wf.mineassault.gun.Gates.Refusal.SWITCHING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GatesTest {
    private static final Set<Refusal> ALL = EnumSet.allOf(Refusal.class);
    private static final Map<Activity, Set<Refusal>> TABLE = Map.of(
            Activity.FIRE, ALL,
            Activity.ACTION, ALL,
            Activity.TUNE, ALL,
            Activity.COOP, EnumSet.of(OWN_ACTION, SWITCHING),
            Activity.COOK_OFF, EnumSet.of(INACTIVE, OWN_ACTION, OTHERS));

    @ParameterizedTest
    @EnumSource(Activity.class)
    void eachConditionAloneRefusesWhereTheTableChecksIt(Activity a) {
        for (Refusal r : Refusal.values()) {
            assertEquals(TABLE.get(a).contains(r) ? r : null, Gates.refusal(a, r::equals), a + " " + r);
        }
        assertNull(Gates.refusal(a, r -> false));
    }

    @Test
    void deadOverBlockedOverOwnActionOverSwitchingOverOthers() {
        List<Refusal> order = List.of(INACTIVE, BLOCKED, OWN_ACTION, SWITCHING, OTHERS);
        for (int i = 0; i < order.size(); i++) {
            Set<Refusal> held = EnumSet.copyOf(order.subList(i, order.size()));
            assertEquals(order.get(i), Gates.refusal(Activity.FIRE, held::contains));
        }
        assertEquals(OWN_ACTION, Gates.refusal(Activity.COOP, ALL::contains));
        assertEquals(INACTIVE, Gates.refusal(Activity.COOK_OFF, ALL::contains));
    }

    @Test
    void asksOnlyCheckedConditionsUntilTheFirstHeld() {
        List<Refusal> asked = new ArrayList<>();
        Gates.refusal(Activity.COOK_OFF, r -> asked.add(r) && r == OWN_ACTION);
        assertEquals(List.of(INACTIVE, OWN_ACTION), asked);
    }
}
