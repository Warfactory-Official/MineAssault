package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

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
     * on smoke it reads as concentric arcs. This one is a hotspot on a broad, dimmer flood that holds ~22% out to
     * the cone edge, so the area around the beam is lit too (a narrow, fast-falling beam hides the surroundings).
     */
    public static final ResourceLocation COOKIE = ResourceLocation.fromNamespaceAndPath("mineassault",
            "textures/light/flashlight.png");
    /** Slot {@code flashlight} without a {@code flashlight} object. */
    public static final Flashlight DEFAULT = new Flashlight(0xFFF4E6, 48, 500, 6, 22, COOKIE);

    /** Half angles (deg) a light on the default cookie is widened to: packs author tight cones (5 / 20) that leave the surroundings dark. */
    public static final float BROAD_INNER = 14, BROAD_OUTER = 42;

    /** The cone the light is drawn with: the default-cookie flashlight is never narrower than the broad flood. */
    public float drawnInner() {
        return cookie.equals(COOKIE) ? Math.max(inner, BROAD_INNER) : inner;
    }

    public float drawnOuter() {
        return cookie.equals(COOKIE) ? Math.max(outer, BROAD_OUTER) : outer;
    }
}
