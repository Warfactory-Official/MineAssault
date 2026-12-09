package com.wf.mineassault.pack.def;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * A piece's rule for one kind of other worn gear (key {@code carrier} / {@code backpack} under {@code gear}):
 * {@code blocked} = that gear cannot be worn with it; else built in (slots on the piece itself, gear refused too).
 */
public record GearDef(boolean blocked, int slots, List<PouchDef> pouches, double maxLoadKg, double contentWeight) {
    public static final GearDef BLOCKED = new GearDef(true, 0, List.of(), 0, 1);

    public GearDef resolved(UnaryOperator<List<PouchDef>> resolve) {
        return blocked ? this : new GearDef(false, slots, resolve.apply(pouches), maxLoadKg, contentWeight);
    }
}
