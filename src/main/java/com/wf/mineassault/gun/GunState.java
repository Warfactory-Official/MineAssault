package com.wf.mineassault.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.RoundItem;
import com.wf.mineassault.pack.def.GunDef.FireMode;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** {@code mag}: magazine / belt feeds. {@code internal}: internal feed, links 1. */
public record GunState(Optional<MagRef> mag, MagContents internal, Optional<Holder<Item>> chamber, Bolt bolt,
                       FireMode mode, Map<Slot, Holder<Item>> attachments) {
    public static final Codec<GunState> CODEC = RecordCodecBuilder.create(i -> i.group(
            MagRef.CODEC.optionalFieldOf("mag").forGetter(GunState::mag),
            MagContents.CODEC.validate(c -> c.links() == 1 ? DataResult.success(c)
                            : DataResult.error(() -> "internal feed links " + c.links()))
                    .optionalFieldOf("internal", MagContents.EMPTY).forGetter(GunState::internal),
            Codecs.item(RoundItem.class).optionalFieldOf("chamber").forGetter(GunState::chamber),
            Codecs.named(Bolt.values()).optionalFieldOf("bolt", Bolt.READY).forGetter(GunState::bolt),
            Codecs.named(FireMode.values()).fieldOf("mode").forGetter(GunState::mode),
            Codec.unboundedMap(Codecs.named(Slot.values()), Codecs.item(AttachmentItem.class))
                    .optionalFieldOf("attachments", Map.of()).forGetter(GunState::attachments)
    ).apply(i, GunState::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, GunState> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.optional(MagRef.STREAM_CODEC), GunState::mag,
            MagContents.STREAM_CODEC, GunState::internal,
            ByteBufCodecs.optional(Codecs.ROUND_STREAM), GunState::chamber,
            Codecs.ordinal(Bolt.values()), GunState::bolt,
            Codecs.ordinal(FireMode.values()), GunState::mode,
            ByteBufCodecs.<RegistryFriendlyByteBuf, Slot, Holder<Item>, Map<Slot, Holder<Item>>>map(HashMap::new,
                    Codecs.ordinal(Slot.values()).cast(), Codecs.ATTACHMENT_STREAM), GunState::attachments,
            GunState::new);

    public GunState {
        if (internal.links() != 1) {
            throw new IllegalArgumentException("internal feed links " + internal.links());
        }
        attachments = Map.copyOf(attachments);
    }

    public GunState withMag(Optional<MagRef> m) {
        return new GunState(m, internal, chamber, bolt, mode, attachments);
    }

    public GunState withInternal(MagContents c) {
        return new GunState(mag, c, chamber, bolt, mode, attachments);
    }

    public GunState withChamber(Optional<Holder<Item>> c, Bolt b) {
        return new GunState(mag, internal, c, b, mode, attachments);
    }

    public GunState withMode(FireMode m) {
        return new GunState(mag, internal, chamber, bolt, m, attachments);
    }
}
