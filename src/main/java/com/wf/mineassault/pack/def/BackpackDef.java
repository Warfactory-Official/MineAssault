package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

/**
 * Worn backpack => WFLib {@code BackpackItem}; {@code display.model} = armour-frame glTF, drawn on {@code body}.
 * {@code maxWeapons < 0} = no gun limit.
 */
public record BackpackDef(ResourceLocation id, Display display, int slots, double massKg, double maxLoadKg,
                          double contentWeight, int maxWeapons) {
}
