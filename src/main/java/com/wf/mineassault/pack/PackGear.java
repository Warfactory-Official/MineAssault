package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GearDef;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.backpack.api.WornGear;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * A pack piece's {@link GearDef}s as WFLib {@code GearHost} answers; built-in specs resolved on first use (pouch items
 * may register later). Built-in own mass 0: the piece's weight comes from its own provider.
 */
public final class PackGear {
    private final @Nullable GearDef carrier;
    private final @Nullable GearDef backpack;
    private volatile @Nullable BackpackSpec carrierSpec;
    private volatile @Nullable BackpackSpec backpackSpec;

    public PackGear(@Nullable GearDef carrier, @Nullable GearDef backpack) {
        this.carrier = carrier;
        this.backpack = backpack;
    }

    private @Nullable GearDef def(WornGear gear) {
        return gear == WornGear.CARRIER ? carrier : backpack;
    }

    public boolean blocks(WornGear gear) {
        return def(gear) != null;
    }

    @Nullable
    public BackpackSpec builtIn(WornGear gear) {
        GearDef d = def(gear);
        if (d == null || d.blocked()) {
            return null;
        }
        BackpackSpec s = gear == WornGear.CARRIER ? carrierSpec : backpackSpec;
        if (s == null) {
            s = new BackpackSpec(d.slots(), 0, d.maxLoadKg(), d.contentWeight(), List.of(), Pouches.of(d.pouches()));
            if (gear == WornGear.CARRIER) {
                carrierSpec = s;
            } else {
                backpackSpec = s;
            }
        }
        return s;
    }
}
