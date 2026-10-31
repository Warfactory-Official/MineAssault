package com.wf.mineassault.pack.def;

import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.ammo.api.AmmoVariant;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Round def: pack-added WFLib variant ({@code variant} non-null, {@code ref == id}) or a reference to an existing one
 * ({@code ref}, WFLib or another pack's); both carry round sounds for {@code ref}. {@code heldModel}: pack variant
 * only; drawn at a gun round node in place of its children while this round fills it.
 */
public record RoundDef(ResourceLocation id, ResourceLocation ref, @Nullable AmmoVariant variant,
                       Map<String, SoundSpec> sounds, @Nullable ResourceLocation heldModel) {
    public boolean adds() {
        return variant != null;
    }
}
