package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** C2S: stop the running {@link MagLoad}; seated rounds stay. */
public record StopMagLoad() implements CustomPacketPayload {
    public static final Type<StopMagLoad> TYPE = new Type<>(MineAssault.id("stop_mag_load"));
    static final StreamCodec<ByteBuf, StopMagLoad> CODEC = StreamCodec.unit(new StopMagLoad());

    @Override
    public Type<StopMagLoad> type() {
        return TYPE;
    }
}
