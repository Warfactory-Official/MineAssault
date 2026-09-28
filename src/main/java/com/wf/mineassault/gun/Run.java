package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.item.RoundItem;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;

/** {@code count} rounds of one kind, adjacent in a feed. */
public record Run(Holder<Item> round, int count) {
    public static final Codec<Run> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codecs.item(RoundItem.class).fieldOf("round").forGetter(Run::round),
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("count").forGetter(Run::count)
    ).apply(i, Run::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, Run> STREAM_CODEC = StreamCodec.composite(
            Codecs.ROUND_STREAM, Run::round, ByteBufCodecs.VAR_INT, Run::count, Run::new);

    public Run {
        if (count < 1) {
            throw new IllegalArgumentException("run count " + count + " < 1");
        }
    }
}
