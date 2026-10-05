package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.Map;

/**
 * One fitted attachment. {@code notch}: rail position (0 off-rail). {@code zero}: index into its sight's zeros.
 * {@code range}: m, active rangefinder zero; > 0 overrides {@code zero}.
 * {@code sensor}: 0 plain, else {@code def().sensors()[sensor - 1]}. {@code children}: its own slots.
 */
public record Mount(Holder<Item> item, int notch, int zero, float range, int sensor, Map<Slot, Mount> children) {
    public static final Codec<Mount> CODEC = Codec.recursive("mount", self -> RecordCodecBuilder.<Mount>create(i -> i.group(
            Codecs.item(AttachmentItem.class).fieldOf("item").forGetter(Mount::item),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("notch", 0).forGetter(Mount::notch),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("zero", 0).forGetter(Mount::zero),
            Codec.floatRange(0, Float.MAX_VALUE).optionalFieldOf("range", 0F).forGetter(Mount::range),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("sensor", 0).forGetter(Mount::sensor),
            Codec.unboundedMap(Codecs.named(Slot.values()), self).optionalFieldOf("children", Map.of())
                    .forGetter(Mount::children)
    ).apply(i, Mount::new)));

    public static final StreamCodec<RegistryFriendlyByteBuf, Mount> STREAM_CODEC = StreamCodec.recursive(
            self -> StreamCodec.composite(
                    Codecs.ATTACHMENT_STREAM, Mount::item,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::notch,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::zero,
                    ByteBufCodecs.FLOAT.map(Mount::nonNegative, r -> r), Mount::range,
                    ByteBufCodecs.VAR_INT.map(Mount::nonNegative, n -> n), Mount::sensor,
                    ByteBufCodecs.<RegistryFriendlyByteBuf, Slot, Mount, Map<Slot, Mount>>map(HashMap::new,
                            Codecs.ordinal(Slot.values()).cast(), self), Mount::children,
                    Mount::new));

    public Mount {
        children = Map.copyOf(children);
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
        return new Mount(item, n, zero, range, sensor, children);
    }

    /** Step zero; clears {@code range}. */
    public Mount withZero(int z) {
        return new Mount(item, notch, z, 0, sensor, children);
    }

    public Mount withRange(float r) {
        return new Mount(item, notch, zero, r, sensor, children);
    }

    public Mount withSensor(int s) {
        return new Mount(item, notch, zero, range, s, children);
    }

    public Mount withChildren(Map<Slot, Mount> c) {
        return new Mount(item, notch, zero, range, sensor, c);
    }

    private static float nonNegative(float r) {
        if (!(r >= 0) || Float.isInfinite(r)) {
            throw new io.netty.handler.codec.DecoderException("bad mount range " + r);
        }
        return r;
    }

    private static int nonNegative(int n) {
        if (n < 0) {
            throw new io.netty.handler.codec.DecoderException("negative mount field " + n);
        }
        return n;
    }
}
