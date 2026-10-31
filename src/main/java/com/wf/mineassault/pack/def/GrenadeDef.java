package com.wf.mineassault.pack.def;

import com.wf.wflib.grenade.api.ChargeSpec;
import net.minecraft.resources.ResourceLocation;

/**
 * Hand grenade. {@code weightKg} also sets the throw: speed = {@link #THROW_K} / sqrt(weight), clamped to
 * [{@link #THROW_MIN}, {@link #THROW_MAX}] blocks/tick. {@code fuseTicks} from spoon release.
 */
public record GrenadeDef(ResourceLocation id, Display display, float weightKg, boolean sticky, float bounce,
                         ResourceLocation warhead, int fuseTicks, boolean impactDetonation, float size, int fragments,
                         int stack) {
    /** 0.4 kg => 0.9 blocks/tick (18 m/s). */
    public static final float THROW_K = 0.569f;
    public static final float THROW_MIN = 0.45f;
    public static final float THROW_MAX = 1.1f;

    public float throwSpeed() {
        return Math.clamp(THROW_K / (float) Math.sqrt(weightKg), THROW_MIN, THROW_MAX);
    }

    public ChargeSpec charge() {
        return new ChargeSpec(warhead, fuseTicks, bounce, sticky, impactDetonation, size, fragments, throwSpeed());
    }

    public float metresPerUnit() {
        return GunDef.MODEL_METRES_PER_UNIT
                * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }
}
