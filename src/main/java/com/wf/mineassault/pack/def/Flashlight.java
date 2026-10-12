package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

/**
 * Weapon light: shadowed spot along the attachment {@code mount} -Z while the gun's light is on. {@code range} m;
 * {@code intensity}: GemRender units (irradiance ~1 at {@code sqrt(intensity)} m); half angles deg.
 */
public record Flashlight(int color, float range, float intensity, float inner, float outer, ResourceLocation cookie) {
    public static final ResourceLocation COOKIE = ResourceLocation.fromNamespaceAndPath("gemrender",
            "textures/light/flashlight.png");
    /** Slot {@code flashlight} without a {@code flashlight} object. */
    public static final Flashlight DEFAULT = new Flashlight(0xFFF4E6, 48, 500, 6, 22, COOKIE);
}
