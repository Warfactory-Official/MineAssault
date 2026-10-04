package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;

/** One reusable authored action clip, attached to an animation family and stored in a separate glTF asset. */
public record MotionDef(ResourceLocation id, ResourceLocation family, GunAction action, ResourceLocation model,
                        String clip, float start, float end, float speed) {
    public MotionDef {
        if (start < 0 || end <= start || speed <= 0 || !Float.isFinite(start) || !Float.isFinite(end)
                || !Float.isFinite(speed)) {
            throw new IllegalArgumentException("motion segment needs finite 0 <= start < end and speed > 0");
        }
    }

    /** Runtime clip key kept distinct from clips embedded in the gun model. */
    public String clipKey() {
        return "@motion/" + id;
    }

    public GunDef.Segment segment() {
        return new GunDef.Segment(clipKey(), start, end, speed);
    }

    public float duration() {
        return (end - start) / speed;
    }
}
