package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/** Units as in the pack: m/s, m/s^2, kg, mm. {@code tracer < 0} => none. {@code casing}: spent case model kind. */
public record RoundDef(ResourceLocation id, Display display, ResourceLocation calibre, float caliberMm, float speed,
                       float projectileMassKg, float drag, float quadraticDrag, float gravity, float damagePerKJ,
                       int pellets, int tracer, @Nullable Pierce pierce, @Nullable Explosive explosive,
                       @Nullable Motor motor, float massKg, float blockPen, Casing casing,
                       Map<String, GunDef.Sound> sounds) {

    public record Pierce(float dt, float dr) {
    }

    /** {@code size <= 0} => warhead's own. */
    public record Explosive(ResourceLocation warhead, float size) {
    }

    /** accel m/s^2, burn s. */
    public record Motor(float accel, float burn) {
    }

    public enum Casing implements Named {
        NONE("none"), PISTOL("pistol"), RIFLE("rifle"), LARGE("large"), SHOTSHELL("shotshell");

        private final String key;

        Casing(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
