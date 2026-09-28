package com.wf.mineassault.pack.def;

import com.google.gson.JsonObject;
import com.wf.wflib.round.effect.ImpactTrigger;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Units as in the pack: m/s, m/s^2, kg, mm. {@code tracer < 0} => none. */
public record RoundDef(ResourceLocation id, Display display, ResourceLocation calibre, float caliberMm, float speed,
                       float projectileMassKg, float drag, float quadraticDrag, float gravity, float damagePerKJ,
                       int pellets, int tracer, @Nullable Pierce pierce, @Nullable Explosive explosive,
                       @Nullable Motor motor, float massKg, float blockPen, List<Effect> effects, Casing casing,
                       Map<String, GunDef.Sound> sounds) {

    public record Pierce(float dt, float dr) {
    }

    /** {@code size <= 0} => warhead's own. */
    public record Explosive(ResourceLocation warhead, float size) {
    }

    /** WFLib impact effect; {@code params} = the entry minus {@code id}/{@code on}/{@code chance}. */
    public record Effect(ResourceLocation id, ImpactTrigger on, float chance, JsonObject params) {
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
