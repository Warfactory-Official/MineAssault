package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.wflib.ammo.Ammo;
import com.wf.wflib.ammo.AmmoItems;
import net.minecraft.resources.ResourceLocation;
import com.wf.mineassault.pack.def.Named;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

final class Codecs {
    /** WFLib ammo variant id; unknown => decode error. */
    static final Codec<ResourceLocation> ROUND = AmmoItems.VARIANT_CODEC;
    /** Unknown variant => {@link DecoderException}. */
    static final StreamCodec<ByteBuf, ResourceLocation> ROUND_STREAM = ResourceLocation.STREAM_CODEC.map(id -> {
        if (Ammo.variant(id) == null) {
            throw new DecoderException("unknown ammo variant " + id);
        }
        return id;
    }, id -> id);
    static final StreamCodec<RegistryFriendlyByteBuf, Holder<Item>> MAGAZINE_STREAM = itemStream(MagazineItem.class);
    static final StreamCodec<RegistryFriendlyByteBuf, Holder<Item>> ATTACHMENT_STREAM =
            itemStream(AttachmentItem.class);

    private Codecs() {
    }

    /** Holder whose value is a {@code type}; anything else fails decode. */
    static Codec<Holder<Item>> item(Class<? extends Item> type) {
        return BuiltInRegistries.ITEM.holderByNameCodec().validate(h -> type.isInstance(h.value())
                ? DataResult.success(h)
                : DataResult.error(() -> h.getRegisteredName() + " is not a " + type.getSimpleName()));
    }

    /** Wrong type => {@link DecoderException}: the sending client disconnects, no cast failure downstream. */
    private static StreamCodec<RegistryFriendlyByteBuf, Holder<Item>> itemStream(Class<? extends Item> type) {
        return ByteBufCodecs.holderRegistry(Registries.ITEM).map(h -> {
            if (!type.isInstance(h.value())) {
                throw new DecoderException(h.getRegisteredName() + " is not a " + type.getSimpleName());
            }
            return h;
        }, h -> h);
    }

    static <E extends Enum<E> & Named> Codec<E> named(E[] values) {
        Map<String, E> byKey = Arrays.stream(values).collect(Collectors.toMap(Named::key, Function.identity()));
        return Codec.STRING.comapFlatMap(k -> {
            E e = byKey.get(k);
            return e != null ? DataResult.success(e) : DataResult.error(() -> "unknown key " + k);
        }, Named::key);
    }

    static <E extends Enum<E>> StreamCodec<ByteBuf, E> ordinal(E[] values) {
        return ByteBufCodecs.idMapper(i -> values[i], Enum::ordinal);
    }
}
