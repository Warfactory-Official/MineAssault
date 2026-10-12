package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C fire session's spread key ({@code FireMath.shotSeed}): own shots predicted with the server's spread. */
public record SpreadKey(long key) implements CustomPacketPayload {
    public static final Type<SpreadKey> TYPE = new Type<>(MineAssault.id("spread_key"));
    public static final StreamCodec<ByteBuf, SpreadKey> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, SpreadKey::key, SpreadKey::new);

    @Override
    public Type<SpreadKey> type() {
        return TYPE;
    }
}
