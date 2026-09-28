package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Magazine / belt seated in a gun. */
public record MagRef(Holder<Item> item, MagContents contents) {
    public static final Codec<MagRef> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codecs.item(MagazineItem.class).fieldOf("item").forGetter(MagRef::item),
            MagContents.CODEC.fieldOf("contents").forGetter(MagRef::contents)
    ).apply(i, MagRef::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, MagRef> STREAM_CODEC = StreamCodec.composite(
            Codecs.MAGAZINE_STREAM, MagRef::item, MagContents.STREAM_CODEC, MagRef::contents, MagRef::new);

    public MagazineDef def() {
        return ((MagazineItem) item.value()).def();
    }

    public MagRef with(MagContents c) {
        return new MagRef(item, c);
    }

    public ItemStack toStack() {
        ItemStack s = new ItemStack(item);
        s.set(ModComponents.MAG_CONTENTS.get(), contents);
        return s;
    }
}
