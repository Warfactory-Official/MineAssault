package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.api.feature.FeatureConfig;
import com.wf.wflib.fire.api.FireType;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Gun {@code delivery} / {@code trigger} (base, {@code fireModes} entries override per mode), {@code altFire},
 * {@code oneHand} (grip toggle allowed; null => pistol brace, {@code Recoil.oneHandAllowed}), {@code features}.
 */
public record Mechanics(Delivery delivery, Trigger trigger, Map<GunDef.FireMode, ModeDef> modes,
                        @Nullable AltFire alt, @Nullable Boolean oneHand, Map<ResourceLocation, FeatureConfig> features) {
    public static final Mechanics NONE = new Mechanics(new Delivery.Round(), new Trigger.Instant(), Map.of(), null,
            null, Map.of());

    public Mechanics {
        modes = Map.copyOf(modes);
        features = Map.copyOf(features);
    }

    public Mechanics withDelivery(Delivery d) {
        return new Mechanics(d, trigger, modes, alt, oneHand, features);
    }

    public Delivery delivery(GunDef.FireMode m) {
        ModeDef d = modes.get(m);
        return d == null || d.delivery() == null ? delivery : d.delivery();
    }

    public Trigger trigger(GunDef.FireMode m) {
        ModeDef d = modes.get(m);
        return d == null || d.trigger() == null ? trigger : d.trigger();
    }

    /** Rounds one shot of mode {@code m} launches together (same sub-tick). */
    public int volley(GunDef.FireMode m) {
        ModeDef d = modes.get(m);
        return d == null ? 1 : d.volley();
    }

    /** What one shot of {@code mode} (alt-fire: {@link #alt}'s mode overrides) uses. */
    public Effective effective(GunDef.FireMode mode, boolean alt) {
        if (alt) {
            ModeDef a = this.alt == null ? null : this.alt.mode();
            if (a == null) {
                throw new IllegalStateException("no alt-fire mode");
            }
            return new Effective(a.delivery() != null ? a.delivery() : delivery(mode),
                    a.trigger() != null ? a.trigger() : trigger(mode), a.volley());
        }
        return new Effective(delivery(mode), trigger(mode), volley(mode));
    }

    /** Alt-fire key fires a shot ({@link AltFire#mode}). */
    public boolean altShot() {
        return alt != null && alt.mode() != null;
    }

    public record Effective(Delivery delivery, Trigger trigger, int volley) {
    }

    /** Null fields => the gun's. */
    public record ModeDef(int volley, @Nullable Delivery delivery, @Nullable Trigger trigger) {
        public static final int MAX_VOLLEY = 16;
    }

    /** {@code mode}: fired without switching; else {@code feature} ({@code GunFeature.alt}). Exactly one. */
    /** {@code aim}: the aim button (right click) fires it instead of aiming down sights (NTM's tau charge). */
    public record AltFire(@Nullable ModeDef mode, @Nullable ResourceLocation feature, boolean aim) {
    }

    public sealed interface Delivery {
        /** Tick-emitted while the trigger is held; feed drains per second. */
        default boolean held() {
            return false;
        }

        /** WFLib round / rocket per shot. */
        record Round() implements Delivery {
        }

        record Guided(GuidedDef def) implements Delivery {
        }

        /** Hitscan; {@code dps}: damage per second at the target; {@code range}: blocks. */
        record Beam(float dps, float range, int color) implements Delivery {
            @Override
            public boolean held() {
                return true;
            }
        }

        /**
         * Fluid feed's fluid as WFLib spray parcels ({@code Sprays.jet}): {@code count} per tick, heading scattered by
         * {@code cone} deg; {@code ignite} non-null => burning stream.
         */
        record Spray(float cone, int count, float dps, @Nullable FireType ignite) implements Delivery {
            @Override
            public boolean held() {
                return true;
            }
        }
    }

    public sealed interface Trigger {
        /** Fires on the press. */
        record Instant() implements Trigger {
        }

        /** Double-action pull: held {@code time} s before the shot; released earlier => no shot. */
        record Pull(float time) implements Trigger {
        }

        /**
         * Released => fires at charge {@code min(held / time, 1)}; under {@code min} => none; held past
         * {@code overcharge} s (0 = never) => fires. Damage / velocity scale linearly from {@code *Min} at {@code min}
         * to 1 at full.
         */
        record Charge(float time, float min, float overcharge, float damageMin, float velocityMin) implements Trigger {
            public float damage(float charge) {
                return damageMin + (1 - damageMin) * scaled(charge);
            }

            public float velocity(float charge) {
                return velocityMin + (1 - velocityMin) * scaled(charge);
            }

            private float scaled(float charge) {
                return min >= 1 ? 1 : Math.clamp((charge - min) / (1 - min), 0, 1);
            }
        }

        /** Spin level 0..1: +1/{@code spinUp} per s held, -1/{@code spinDown} per s released; fires at 1. */
        record Windup(float spinUp, float spinDown) implements Trigger {
        }
    }
}
