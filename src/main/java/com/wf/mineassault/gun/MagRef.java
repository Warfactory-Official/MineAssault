package com.wf.mineassault.gun;

import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagazineItems;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Magazine / belt seated in a gun. {@code reserve}: bottom rounds of a coupled magazine ({@link MagazineDef#coupled})
 * in the halves not yet flipped to; the fed half = the rounds above it. Seating / flipping feeds from the top half
 * holding rounds.
 */
public record MagRef(Holder<Item> item, MagContents contents, int reserve) {
    public static final Codec<MagRef> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codecs.item(PackMagazineItem.class).fieldOf("item").forGetter(MagRef::item),
            MagContents.CODEC.fieldOf("contents").forGetter(MagRef::contents),
            Codec.intRange(0, Integer.MAX_VALUE).optionalFieldOf("reserve", 0).forGetter(MagRef::reserve)
    ).apply(i, MagRef::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, MagRef> STREAM_CODEC = StreamCodec.composite(
            Codecs.MAGAZINE_STREAM, MagRef::item, MagContents.STREAM_CODEC, MagRef::contents,
            ByteBufCodecs.VAR_INT, MagRef::reserve, MagRef::new);

    public MagRef(Holder<Item> item, MagContents contents) {
        this(item, contents, 0);
    }

    public MagazineDef def() {
        return ((PackMagazineItem) item.value()).def();
    }

    public MagRef with(MagContents c) {
        return new MagRef(item, c, reserve);
    }

    /** Boxless belt: fed dry => nothing left in the gun. */
    public boolean loose() {
        MagazineDef d = def();
        return d.feed() == MagazineDef.Feed.BELT && d.display().model() == null;
    }

    /** Rounds the fed half can still feed. */
    public int live() {
        return Math.max(contents.total() - reserve, 0);
    }

    /** Fed half dry, a reserved half holding rounds. */
    public boolean flippable() {
        return live() == 0 && reserve > 0 && !contents.isEmpty();
    }

    /** Fed from the top half with rounds. */
    public MagRef seated() {
        MagazineDef d = def();
        return new MagRef(item, contents, reserve(contents.total(), d.capacity(), d.coupled()));
    }

    /** Coupled half index fed, 0 = first ({@code multiMagazineTransform} order). */
    public int half() {
        MagazineDef d = def();
        return d.coupled() <= 1 ? 0 : d.coupled() - 1 - reserve / d.capacity();
    }

    /** Rounds below the top half holding any: {@code capacity (ceil(n / capacity) - 1)}; uncoupled 0. */
    public static int reserve(int n, int capacity, int coupled) {
        return coupled <= 1 || n == 0 ? 0 : capacity * ((n + capacity - 1) / capacity - 1);
    }

    public ItemStack toStack() {
        ItemStack s = new ItemStack(item);
        s.set(MagazineItems.CONTENTS.get(), contents);
        return s;
    }
}
