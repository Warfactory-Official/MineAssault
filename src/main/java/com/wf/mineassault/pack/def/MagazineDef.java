package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.joml.Vector2fc;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * {@code hudShape} empty => generated from {@code feed}. {@code coupled}: magazines taped together, {@code capacity}
 * each; one feeds at a time ({@code MagRef.half}). {@code roundNodes}: own model node -> round index
 * ({@code capacity * half + i}), drawn while that half holds more than {@code i}. {@code belt}: link drawn per round
 * between the box's {@code belt_spawn} and the gun's {@code belt_feed} (no spawn: hanging from the feed).
 */
public record MagazineDef(ResourceLocation id, Display display, ResourceLocation calibre, int capacity, Feed feed,
                          int maxLinks, float massKg, List<Vector2fc> hudShape, int coupled,
                          Map<String, Integer> roundNodes, @Nullable MassProperties massProperties,
                          @Nullable Belt belt) {
    public static final int MAX_HUD_POINTS = 32;
    public static final int MAX_COUPLED = 8;

    public MagazineDef(ResourceLocation id, Display display, ResourceLocation calibre, int capacity, Feed feed,
                       int maxLinks, float massKg, List<Vector2fc> hudShape, int coupled,
                       Map<String, Integer> roundNodes) {
        this(id, display, calibre, capacity, feed, maxLinks, massKg, hudShape, coupled, roundNodes, null, null);
    }

    /** {@code link}: model of one link + round (origin on the cartridge axis, X along the belt, Z = cartridge axis, m);
     * {@code pitch} m. */
    public record Belt(ResourceLocation link, float pitch) {
    }

    /** Rounds one link holds: {@code capacity} per coupled magazine. */
    public int perLink() {
        return capacity * coupled;
    }

    public float metresPerUnit() {
        return GunDef.MODEL_METRES_PER_UNIT
                * (display.thirdPerson() == null ? 1 : display.thirdPerson().scale().x());
    }

    public enum Feed implements Named {
        BOX("box"), BELT("belt");

        private final String key;

        Feed(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }
    }
}
