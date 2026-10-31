package com.wf.mineassault.pack.def;

import com.wf.wflib.missile.api.SeekerMode;
import com.wf.wflib.recon.api.Band;
import net.minecraft.resources.ResourceLocation;

/**
 * Gun {@code guided} block. Times s, angles deg, distances blocks, speeds m/s; {@code decoyChance} = one roll per
 * flare salvo.
 */
public record GuidedDef(Seeker seeker, Missile missile, float lockTime, float lockCone, float lockRange,
                        float lockGrace, boolean requireLock, float minSignature, Targets targets, float decoyChance,
                        float seekerFov, float launchSpeed) {

    public int lockTicks() {
        return Math.max(1, Math.round(lockTime * 20));
    }

    public int graceTicks() {
        return Math.round(lockGrace * 20);
    }

    /** {@code band}: signature the lock reads against {@code minSignature}. */
    public enum Seeker implements Named {
        INFRARED("infrared", SeekerMode.INFRARED, Band.THERMAL), OPTICAL("optical", SeekerMode.OPTICAL, Band.THERMAL),
        ACTIVE_RADAR("active_radar", SeekerMode.ACTIVE_RADAR, Band.RADAR);

        private final String key;
        public final SeekerMode mode;
        public final Band band;

        Seeker(String key, SeekerMode mode, Band band) {
            this.key = key;
            this.mode = mode;
            this.band = band;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Targets implements Named {
        ANY("any"), VEHICLES("vehicles"), AIR("air");

        private final String key;

        Targets(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public sealed interface Missile {
    }

    /** WFLib {@code MissilePresetRegistry} id; flies the preset's own stages. */
    public record Preset(ResourceLocation id) implements Missile {
    }

    /**
     * {@code speed} m/s cruise, {@code accel} m/s^2, {@code burn} s, {@code drag} 1/m after burn-out (guided glide),
     * {@code maxG} g, full from {@code gSpeed} m/s, {@code proximity} blocks, {@code impactDamage} / {@code health} HP, {@code blast} blocks
     * (0 = warhead's own).
     */
    public record Inline(ResourceLocation model, ResourceLocation warhead, float speed, float accel, float burn,
                         float drag, float maxG, float gSpeed, float proximity, float impactDamage, float blast,
                         boolean breaksBlocks, float health) implements Missile {
    }
}
