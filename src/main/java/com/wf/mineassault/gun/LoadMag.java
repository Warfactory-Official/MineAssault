package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.magazine.api.LoadPreset;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** C2S: start loading the main-hand magazine by a {@link LoadPreset} ({@link MagLoad}). */
public record LoadMag(int seq, ResourceLocation primary, Optional<ResourceLocation> mix, LoadPreset.Pattern pattern,
                      int count) implements CustomPacketPayload {
    public static final Type<LoadMag> TYPE = new Type<>(MineAssault.id("load_mag"));
    static final StreamCodec<RegistryFriendlyByteBuf, LoadMag> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, LoadMag::seq,
            ResourceLocation.STREAM_CODEC, LoadMag::primary,
            ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC), LoadMag::mix,
            ByteBufCodecs.idMapper(i -> LoadPreset.Pattern.values()[i], LoadPreset.Pattern::ordinal), LoadMag::pattern,
            ByteBufCodecs.VAR_INT, LoadMag::count,
            LoadMag::new);

    public static LoadMag of(int seq, LoadPreset p) {
        LoadPreset.Mix m = p.mix();
        return new LoadMag(seq, p.primary(), m == null ? Optional.empty() : Optional.of(m.round()),
                m == null ? LoadPreset.Pattern.EVERY_NTH : m.pattern(), m == null ? 1 : m.count());
    }

    /** Null => malformed mix count. */
    @Nullable
    public LoadPreset preset() {
        if (mix.isPresent() && count < 1) {
            return null;
        }
        return new LoadPreset(primary, mix.map(m -> new LoadPreset.Mix(m, pattern, count)).orElse(null));
    }

    @Override
    public Type<LoadMag> type() {
        return TYPE;
    }
}
