package com.wf.mineassault.craft;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: craft {@code recipe} at the open station. */
public record CraftRequest(ResourceLocation recipe, int times) implements CustomPacketPayload {
    public static final Type<CraftRequest> TYPE = new Type<>(MineAssault.id("craft"));
    static final StreamCodec<ByteBuf, CraftRequest> CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, CraftRequest::recipe, ByteBufCodecs.VAR_INT, CraftRequest::times,
            CraftRequest::new);

    @Override
    public Type<CraftRequest> type() {
        return TYPE;
    }
}
