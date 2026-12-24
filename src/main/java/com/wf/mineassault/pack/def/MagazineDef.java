package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2fc;
import org.joml.Vector3fc;

import java.util.List;
import java.util.Map;

/**
 * {@code hudShape} empty => generated from {@code feed}. {@code coupled}: magazines taped together, {@code capacity}
 * each; one feeds at a time ({@code MagRef.half}). {@code roundNodes}: own model node -> round index
 * ({@code capacity * half + i}), drawn while that half holds more than {@code i}. {@code belt}: link drawn per round
 * from the gun's {@code belt_feed}: into the modelled box, else hanging. {@code loadSecondsPerRound} 0 => server
 * {@code magLoadSecondsPerRound}.
 */
public record MagazineDef(ResourceLocation id, Display display, ResourceLocation calibre, int capacity, Feed feed,
                          int maxLinks, float massKg, List<Vector2fc> hudShape, int coupled,
                          Map<String, Integer> roundNodes, @Nullable MassProperties massProperties,
                          @Nullable Belt belt, float loadSecondsPerRound, @Nullable Load load) {
    public static final int MAX_HUD_POINTS = 32;
    public static final int MAX_COUPLED = 8;

    public MagazineDef(ResourceLocation id, Display display, ResourceLocation calibre, int capacity, Feed feed,
                       int maxLinks, float massKg, List<Vector2fc> hudShape, int coupled,
                       Map<String, Integer> roundNodes) {
        this(id, display, calibre, capacity, feed, maxLinks, massKg, hudShape, coupled, roundNodes, null, null, 0, null);
    }

    /**
     * {@code link}: model of one link + round (origin on the cartridge axis, X along the belt, Z = cartridge axis, m);
     * {@code pitch} m. {@code empty}: the link alone, same frame, X = away from the gun on the exit side.
     * {@code disintegrating}: a loose {@code empty} leaves with each spent case; else they hang joined from
     * {@code belt_exit}.
     */
    public record Belt(ResourceLocation link, float pitch, ResourceLocation empty, boolean disintegrating) {
    }

    /**
     * Where rounds go in, model units: {@code at} = mouth centre, {@code up} out of it, {@code nose} = bullet direction.
     * Null => at {@code ma_mount}, +Y, -Z.
     */
    public record Load(Vector3fc at, Vector3fc up, Vector3fc nose) {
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
