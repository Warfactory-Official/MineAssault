package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.attach.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.AmmoCodecs;
import com.wf.wflib.magazine.api.MagContents;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * One fitted attachment. {@code notch}: rail position (0 off-rail). {@code zero}: index into its sight's zeros.
 * {@code range}: m, active rangefinder zero; > 0 overrides {@code zero}.
 * {@code sensor}: {@link AttachmentDef#sensor}. {@code children}: its own slots.
 * {@code rounds} / {@code chamber} / {@code bolt}: {@code def().weapon()} feed (links 1), chambered round, bolt;
 * {@code zero} then indexes {@code weapon.ads.zeros}. {@code used}: dp lost ({@code def().durability()}); {@code dirt}: fouling {@code [0, 1]}.
 * {@code relief}: ADS eye, {@link com.wf.mineassault.attach.EyeRelief#STEP_MM} steps back from the sight's default.
 */
public record Mount(Holder<Item> item, int notch, int zero, float range, int sensor, Map<Slot, Mount> children,
                    MagContents rounds, Optional<ResourceLocation> chamber, Bolt bolt, float used, float dirt,
                    int relief) {
    public static final Codec<Mount> CODEC = Codec.recursive("mount", self -> RecordCodecBuilder.<Mount>create(i -> i.group(
            Codecs.item(AttachmentItem.class).fieldOf("item").forGetter(Mount::item),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("notch", 0).forGetter(Mount::notch),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("zero", 0).forGetter(Mount::zero),
            Codec.floatRange(0, Float.MAX_VALUE).optionalFieldOf("range", 0F).forGetter(Mount::range),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("sensor", 0).forGetter(Mount::sensor),
            Codec.unboundedMap(Slot.CODEC, self).optionalFieldOf("children", Map.of())
                    .forGetter(Mount::children),
            MagContents.CODEC.validate(c -> c.links() == 1 ? DataResult.success(c)
                            : DataResult.error(() -> "mount rounds links " + c.links()))
                    .optionalFieldOf("rounds", MagContents.EMPTY).forGetter(Mount::rounds),
            AmmoCodecs.VARIANT.optionalFieldOf("chamber").forGetter(Mount::chamber),
            Codecs.named(Bolt.values()).optionalFieldOf("bolt", Bolt.READY).forGetter(Mount::bolt),
            Codec.floatRange(0, Float.MAX_VALUE).optionalFieldOf("used", 0F).forGetter(Mount::used),
            Codec.floatRange(0, 1).optionalFieldOf("dirt", 0F).forGetter(Mount::dirt),
            Codec.INT.optionalFieldOf("relief", 0).forGetter(Mount::relief)
    ).apply(i, Mount::new)));

    /** Weapon feed + chamber + bolt + used; one stream field (composite takes at most 6). */
    private record Loaded(MagContents rounds, Optional<ResourceLocation> chamber, Bolt bolt, float used, float dirt) {
        static final StreamCodec<RegistryFriendlyByteBuf, Loaded> STREAM_CODEC = StreamCodec.composite(
                MagContents.STREAM_CODEC, Loaded::rounds,
                ByteBufCodecs.optional(AmmoCodecs.VARIANT_STREAM).cast(), Loaded::chamber,
                Codecs.ordinal(Bolt.values()), Loaded::bolt,
                ByteBufCodecs.FLOAT.map(Mount::nonNegative, u -> u), Loaded::used,
                ByteBufCodecs.FLOAT.map(Mount::nonNegative, u -> u), Loaded::dirt,
                Loaded::new);
    }

    /** Fit state; children + weapon load as one stream field. */
    private record Tail(Map<Slot, Mount> children, Loaded loaded, int relief) {
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, Mount> STREAM_CODEC = StreamCodec.recursive(
            self -> StreamCodec.composite(
                    Codecs.ATTACHMENT_STREAM, Mount::item,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::notch,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::zero,
                    ByteBufCodecs.FLOAT.map(Mount::nonNegative, r -> r), Mount::range,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::sensor,
                    StreamCodec.composite(
                            ByteBufCodecs.<RegistryFriendlyByteBuf, Slot, Mount, Map<Slot, Mount>>map(HashMap::new,
                                    Slot.STREAM_CODEC.cast(), self), Tail::children,
                            Loaded.STREAM_CODEC, Tail::loaded,
                            ByteBufCodecs.VAR_INT, Tail::relief,
                            Tail::new), m -> new Tail(m.children, new Loaded(m.rounds, m.chamber, m.bolt, m.used, m.dirt), m.relief),
                    (item, notch, zero, range, sensor, tail) -> new Mount(item, notch, zero, range, sensor,
                            tail.children, tail.loaded.rounds, tail.loaded.chamber, tail.loaded.bolt,
                            tail.loaded.used, tail.loaded.dirt, tail.relief)));

    public Mount {
        children = Slot.sorted(children);
        if (rounds.links() != 1) {
            throw new IllegalArgumentException("mount rounds links " + rounds.links());
        }
    }

    public Mount(Holder<Item> item, int notch, int zero, float range, int sensor, Map<Slot, Mount> children,
                 MagContents rounds, Optional<ResourceLocation> chamber, Bolt bolt) {
        this(item, notch, zero, range, sensor, children, rounds, chamber, bolt, 0, 0, 0);
    }

    public Mount(Holder<Item> item, int notch, int zero, float range, int sensor, Map<Slot, Mount> children) {
        this(item, notch, zero, range, sensor, children, MagContents.EMPTY, Optional.empty(), Bolt.READY);
    }

    public Mount(Holder<Item> item, int notch, int zero, int sensor, Map<Slot, Mount> children) {
        this(item, notch, zero, 0, sensor, children);
    }

    public Mount(Holder<Item> item, int notch, int zero, Map<Slot, Mount> children) {
        this(item, notch, zero, 0, 0, children);
    }

    public static Mount of(Holder<Item> item, int notch) {
        return new Mount(item, notch, 0, Map.of());
    }

    public AttachmentDef def() {
        return ((AttachmentItem) item.value()).def();
    }

    public Mount withNotch(int n) {
        return new Mount(item, n, zero, range, sensor, children, rounds, chamber, bolt, used, dirt, relief);
    }

    /** Step zero; clears {@code range}. */
    public Mount withZero(int z) {
        return new Mount(item, notch, z, 0, sensor, children, rounds, chamber, bolt, used, dirt, relief);
    }

    public Mount withRange(float r) {
        return new Mount(item, notch, zero, r, sensor, children, rounds, chamber, bolt, used, dirt, relief);
    }

    public Mount withSensor(int s) {
        return new Mount(item, notch, zero, range, s, children, rounds, chamber, bolt, used, dirt, relief);
    }

    public Mount withChildren(Map<Slot, Mount> c) {
        return new Mount(item, notch, zero, range, sensor, c, rounds, chamber, bolt, used, dirt, relief);
    }

    public Mount withLoaded(MagContents r, Optional<ResourceLocation> c, Bolt b) {
        return new Mount(item, notch, zero, range, sensor, children, r, c, b, used, dirt, relief);
    }

    public Mount withUsed(float u) {
        return new Mount(item, notch, zero, range, sensor, children, rounds, chamber, bolt, u, dirt, relief);
    }

    public Mount withDirt(float d) {
        return new Mount(item, notch, zero, range, sensor, children, rounds, chamber, bolt, used, Math.clamp(d, 0, 1), relief);
    }

    public Mount withRelief(int r) {
        return new Mount(item, notch, zero, range, sensor, children, rounds, chamber, bolt, used, dirt, r);
    }

    private static float nonNegative(float r) {
        if (!(r >= 0) || Float.isInfinite(r)) {
            throw new DecoderException("bad mount range " + r);
        }
        return r;
    }

    private static int nonNegative(int n) {
        if (n < 0) {
            throw new DecoderException("negative mount field " + n);
        }
        return n;
    }
}
