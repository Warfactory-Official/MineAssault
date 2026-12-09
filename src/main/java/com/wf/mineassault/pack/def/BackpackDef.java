package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Worn backpack => WFLib {@code BackpackItem}; {@code display.model} = armour-frame glTF, drawn on {@code body}.
 * {@code maxWeapons < 0} = no gun limit. {@code pouches} lead the {@code slots}.
 */
public record BackpackDef(ResourceLocation id, Display display, int slots, double massKg, double maxLoadKg,
                          double contentWeight, int maxWeapons, List<PouchDef> pouches,
                          @org.jetbrains.annotations.Nullable GearDef carrierGear) {

    /** Pouch {@code accepts} resolved (own + built-in rig). */
    public BackpackDef resolved(UnaryOperator<List<PouchDef>> resolve) {
        return new BackpackDef(id, display, slots, massKg, maxLoadKg, contentWeight, maxWeapons, resolve.apply(pouches),
                carrierGear == null ? null : carrierGear.resolved(resolve));
    }
}
