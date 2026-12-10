package com.wf.mineassault.pack.def;

import com.wf.wflib.backpack.api.WornGear;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A piece's rule for one kind of other worn gear (key = {@code WornGear.key} under {@code gear}):
 * {@code blocked} = that gear cannot be worn with it; else built in (slots on the piece itself, gear refused too).
 */
public record GearDef(boolean blocked, int slots, List<PouchDef> pouches, double maxLoadKg, double contentWeight,
                      int filters) {
    public static final GearDef BLOCKED = new GearDef(true, 0, List.of(), 0, 1, 0);

    public GearDef resolved(UnaryOperator<List<PouchDef>> resolve) {
        return blocked ? this : new GearDef(false, slots, resolve.apply(pouches), maxLoadKg, contentWeight,
                filters);
    }

    public static Map<WornGear, GearDef> resolved(Map<WornGear, GearDef> gear, UnaryOperator<List<PouchDef>> resolve) {
        Map<WornGear, GearDef> out = new EnumMap<>(WornGear.class);
        gear.forEach((k, v) -> out.put(k, v.resolved(resolve)));
        return Collections.unmodifiableMap(out);
    }
}
