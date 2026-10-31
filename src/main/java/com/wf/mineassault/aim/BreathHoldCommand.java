package com.wf.mineassault.aim;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** C2S breath-hold key edge; the server owns eligibility, expiry, and cooldown timing. */
public record BreathHoldCommand(boolean pressed) implements CustomPacketPayload {
    public static final Type<BreathHoldCommand> TYPE = new Type<>(MineAssault.id("breath_hold"));
    public static final StreamCodec<ByteBuf, BreathHoldCommand> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, BreathHoldCommand::pressed, BreathHoldCommand::new);

    @Override
    public Type<BreathHoldCommand> type() {
        return TYPE;
    }
}
