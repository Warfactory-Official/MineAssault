package com.wf.mineassault.fire;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** C2S: alt-fire key on a gun whose {@code altFire.feature} is set. */
public record AltFeature() implements CustomPacketPayload {
    public static final Type<AltFeature> TYPE = new Type<>(MineAssault.id("alt_feature"));
    public static final StreamCodec<ByteBuf, AltFeature> CODEC = StreamCodec.unit(new AltFeature());

    @Override
    public Type<AltFeature> type() {
        return TYPE;
    }
}
