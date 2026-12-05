package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** C2S: start unloading the main-hand magazine ({@link MagLoad}). */
public record UnloadMag(int seq) implements CustomPacketPayload {
    public static final Type<UnloadMag> TYPE = new Type<>(MineAssault.id("unload_mag"));
    static final StreamCodec<ByteBuf, UnloadMag> CODEC = ByteBufCodecs.VAR_INT.map(UnloadMag::new, UnloadMag::seq);

    @Override
    public Type<UnloadMag> type() {
        return TYPE;
    }
}
