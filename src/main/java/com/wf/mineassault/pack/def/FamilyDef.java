package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** Shared internals: members' part items interchange. {@code maintenance}: members' defaults (gun block wins). */
public record FamilyDef(ResourceLocation id, String name, List<ResourceLocation> members,
                        Maintenance.Authored maintenance) {
    public FamilyDef {
        members = List.copyOf(members);
    }
}
