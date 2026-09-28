package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Units as in the pack: m/s, m/s^2, kg, mm. {@code tracer < 0} => none. */
public record RoundDef(ResourceLocation id, Display display, ResourceLocation calibre, float caliberMm, float speed,
                       float projectileMassKg, float drag, float quadraticDrag, float gravity, float damagePerKJ,
                       int pellets, int tracer, @Nullable Pierce pierce, @Nullable Explosive explosive,
                       @Nullable Motor motor, float massKg, float blockPen) {

    public record Pierce(float dt, float dr) {
    }

    /** {@code size <= 0} => warhead's own. */
    public record Explosive(ResourceLocation warhead, float size) {
    }

    /** accel m/s^2, burn s. */
    public record Motor(float accel, float burn) {
    }
}
