package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C: {@link MagLoad} session {@code seq} refused or ended. */
public record LoadEnded(int seq) implements CustomPacketPayload {
    public static final Type<LoadEnded> TYPE = new Type<>(MineAssault.id("load_ended"));
    public static final StreamCodec<ByteBuf, LoadEnded> CODEC = ByteBufCodecs.VAR_INT.map(LoadEnded::new,
            LoadEnded::seq);

    @Override
    public Type<LoadEnded> type() {
        return TYPE;
    }
}
