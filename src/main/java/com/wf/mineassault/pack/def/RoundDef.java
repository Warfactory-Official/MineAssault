package com.wf.mineassault.pack.def;

import com.wf.wflib.ammo.AmmoVariant;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Round def: pack-added WFLib variant ({@code variant} non-null, {@code ref == id}) or a reference to an existing one
 * ({@code ref}, WFLib or another pack's); both carry round sounds for {@code ref}.
 */
public record RoundDef(ResourceLocation id, ResourceLocation ref, @Nullable AmmoVariant variant,
                       Map<String, GunDef.Sound> sounds) {
    public boolean adds() {
        return variant != null;
    }
}
