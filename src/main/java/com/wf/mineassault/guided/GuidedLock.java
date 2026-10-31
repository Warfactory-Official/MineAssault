package com.wf.mineassault.guided;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C to the shooter: lock target entity id ({@code -1} none), progress ticks, locked. */
public record GuidedLock(int target, int progress, boolean locked) implements CustomPacketPayload {
    public static final Type<GuidedLock> TYPE = new Type<>(MineAssault.id("guided_lock"));
    static final StreamCodec<ByteBuf, GuidedLock> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, GuidedLock::target, ByteBufCodecs.VAR_INT, GuidedLock::progress,
            ByteBufCodecs.BOOL, GuidedLock::locked, GuidedLock::new);

    @Override
    public Type<GuidedLock> type() {
        return TYPE;
    }
}
