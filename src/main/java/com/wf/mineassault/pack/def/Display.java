package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Fields shared by every def type. {@code model == null} => flat item icon. */
public record Display(@Nullable ResourceLocation model, List<Skin> skins, @Nullable Transform gui,
                      @Nullable Transform ground, @Nullable Transform frame, @Nullable Transform thirdPerson) {

    public record Skin(String name, ResourceLocation texture, @Nullable ResourceLocation glow) {
    }
}
