package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Worn backpack => WFLib {@code BackpackItem}; {@code display.model} = armour-frame glTF, drawn on {@code body}.
 * {@code maxWeapons < 0} = no gun limit. {@code pouches} lead the {@code slots}.
 */
public record BackpackDef(ResourceLocation id, Display display, int slots, double massKg, double maxLoadKg,
                          double contentWeight, int maxWeapons, List<PouchDef> pouches) {

    public BackpackDef withPouches(List<PouchDef> pouches) {
        return new BackpackDef(id, display, slots, massKg, maxLoadKg, contentWeight, maxWeapons, pouches);
    }
}
