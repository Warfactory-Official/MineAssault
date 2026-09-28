package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3fc;

import java.util.List;
import java.util.Map;

/**
 * {@code magazines}: {@code feed.accepts} with tags expanded, pack order; empty for {@link Feed.Internal}.
 * {@code coopReload}: explicit, else belt feed or every accepted round explosive.
 * {@code poseSet}: third-person body animation set ({@code thirdPerson.animation}, {@code PoseSets}).
 * {@code flash}: muzzle effect preset at {@code socket_muzzle}.
 */
public record GunDef(ResourceLocation id, Display display, Feed feed, Action action, List<FireMode> fireModes,
                     int burst, float rpm, float velocityFactor, float damageFactor, Spread spread, Recoil recoil,
                     Ads ads, Viewmodel viewmodel, List<String> hide, Map<Slot, SlotDef> slots,
                     Map<GunAction, List<Segment>> animations, Map<String, Sound> sounds, float massKg,
                     boolean coopReload, boolean bipod, ResourceLocation poseSet, Flash flash,
                     List<ResourceLocation> magazines) {

    public GunDef resolved(List<ResourceLocation> magazines, boolean coopReload) {
        return new GunDef(id, display, feed, action, fireModes, burst, rpm, velocityFactor, damageFactor, spread,
                recoil, ads, viewmodel, hide, slots, animations, sounds, massKg, coopReload, bipod, poseSet, flash,
                List.copyOf(magazines));
    }

    public sealed interface Feed {
        record Magazine(Accepts accepts) implements Feed {
        }

        record Belt(Accepts accepts) implements Feed {
        }

        record Internal(int capacity, List<ResourceLocation> calibres, boolean perRound) implements Feed {
        }
    }

    /** Exactly one of {@code tag}, {@code ids}. */
    public record Accepts(@Nullable ResourceLocation tag, List<ResourceLocation> ids) {
    }

    /** Degrees, cone half-angle. */
    public record Spread(float stand, float kneel, float prone, float move, float ads) {
    }

    public record Recoil(List<CurveKey> pitch, List<CurveKey> yaw, float ads, float kneel, float pronePitch,
                         float proneYaw, float recoveryDelay, float recoveryRate) {
    }

    /** time s; offset deg drawn uniformly from {@code [min, max]}. */
    public record CurveKey(float time, float min, float max) {
    }

    public record Ads(float time, float zoom, @Nullable String aimNode) {
    }

    public record Viewmodel(Transform base, Transform hip, Transform aim, Transform sprint) {
    }

    public record SlotDef(List<ResourceLocation> accepts, String node, Transform transform,
                          @Nullable ResourceLocation defaultAttachment, Map<ResourceLocation, Placement> placement) {
    }

    public record Placement(@Nullable String node, Transform transform, @Nullable Vector3fc aimOffset,
                            @Nullable Vector3fc aimRotate, List<String> hide, List<String> show) {
    }

    /** {@code clip == "*"}: every animation of the model on one timeline. */
    public record Segment(String clip, float start, float end, float speed) {
    }

    public record Sound(ResourceLocation event, float volume, float pitch, float pitchRandom, float range,
                        float delay) {
    }

    public enum Flash implements Named {
        NONE("none"), PISTOL("pistol"), RIFLE("rifle"), SHOTGUN("shotgun"), MG("mg"), SNIPER("sniper"),
        LAUNCHER("launcher"), SUPPRESSED("suppressed");

        private final String key;

        Flash(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum Action implements Named {
        OPEN("open"), CLOSED("closed"), MANUAL("manual");

        private final String key;

        Action(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }

    public enum FireMode implements Named {
        SEMI("semi"), AUTO("auto"), BURST("burst");

        private final String key;

        FireMode(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
