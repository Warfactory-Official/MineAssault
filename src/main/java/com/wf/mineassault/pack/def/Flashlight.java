package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import com.wf.wflib.platform.ids.Ids;

/**
 * Weapon light: shadowed spot along the attachment {@code mount} -Z while the gun's light is on. {@code range} m;
 * {@code intensity}: GemRender units (irradiance ~1 at {@code sqrt(intensity)} m); half angles deg. {@code ir}: infrared
 * illuminator, seen only through night vision / IR sensors.
 */
public record Flashlight(int color, float range, float intensity, float inner, float outer, ResourceLocation cookie,
                         boolean ir) {
    public Flashlight(int color, float range, float intensity, float inner, float outer, ResourceLocation cookie) {
        this(color, range, intensity, inner, outer, cookie, false);
    }

    /**
     * GemRender's own cookie has a dark ring then a bright one (8 -> 24 of 255 at half the radius): on the ground or
     * on smoke it reads as concentric arcs. This one is a smooth hotspot: full at the axis, easing to nothing at the
     * cone edge.
     */
    public static final ResourceLocation COOKIE = Ids.of("mineassault",
            "textures/light/flashlight.png");
    /** Slot {@code flashlight} without a {@code flashlight} object. */
    public static final Flashlight DEFAULT = new Flashlight(0xFFF4E6, 48, 500, 6, 22, COOKIE);

    /**
     * The light around the focused beam: a real torch throws a small hotspot and a wide, dim skirt. Drawn as a second
     * shadowed spot on the same axis, {@link #SPILL_OUTER} deg half angle, tapering from the axis to the edge, at
     * {@link #SPILL_FRACTION} of the beam's intensity and no further than {@link #SPILL_RANGE} m. {@link #SPILL_SOFTNESS}
     * flattens its near field (falloff 1 / (d^2 + 25)): the skirt stays visible on a wall 8 m off without blowing out
     * the floor at your feet.
     */
    public static final float SPILL_OUTER = 68, SPILL_FRACTION = 0.30F, SPILL_RANGE = 24, SPILL_SOFTNESS = 5;
}
