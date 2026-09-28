package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.LoadPreset;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.Item;

import java.util.Optional;

/** C2S: load the main-hand magazine from the inventory by a {@link LoadPreset}; kinds checked server-side. */
public record FillMag(Holder<Item> primary, Optional<Holder<Item>> mix, LoadPreset.Pattern pattern, int count)
        implements CustomPacketPayload {
    public static final Type<FillMag> TYPE = new Type<>(MineAssault.id("fill_mag"));
    static final StreamCodec<RegistryFriendlyByteBuf, FillMag> CODEC = StreamCodec.composite(
            ByteBufCodecs.holderRegistry(Registries.ITEM), FillMag::primary,
            ByteBufCodecs.optional(ByteBufCodecs.holderRegistry(Registries.ITEM)), FillMag::mix,
            ByteBufCodecs.idMapper(i -> LoadPreset.Pattern.values()[i], LoadPreset.Pattern::ordinal), FillMag::pattern,
            ByteBufCodecs.VAR_INT, FillMag::count,
            FillMag::new);

    public LoadPreset preset() {
        return new LoadPreset(primary, mix.map(m -> new LoadPreset.Mix(m, pattern, count)).orElse(null));
    }

    @Override
    public Type<FillMag> type() {
        return TYPE;
    }
}
