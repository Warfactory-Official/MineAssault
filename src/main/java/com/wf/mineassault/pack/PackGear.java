package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GearDef;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.backpack.api.WornGear;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * A pack piece's {@link GearDef}s as WFLib {@code GearHost} answers; built-in specs resolved on first use (pouch items
 * may register later). Built-in own mass 0: the piece's weight comes from its own provider.
 */
public final class PackGear {
    private final Map<WornGear, GearDef> defs;
    private final BackpackSpec[] specs = new BackpackSpec[WornGear.values().length];

    public PackGear(Map<WornGear, GearDef> defs) {
        this.defs = defs;
    }

    public boolean blocks(WornGear gear) {
        return defs.containsKey(gear);
    }

    @Nullable
    public BackpackSpec builtIn(WornGear gear) {
        GearDef d = defs.get(gear);
        if (d == null || d.blocked()) {
            return null;
        }
        BackpackSpec s = specs[gear.ordinal()];
        if (s == null) {
            s = new BackpackSpec(d.slots(), 0, d.maxLoadKg(), d.contentWeight(), List.of(), Pouches.of(d.pouches(), d.filters()));
            specs[gear.ordinal()] = s;
        }
        return s;
    }
}
