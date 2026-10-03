package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C authoritative breath-hold state and remaining server-tick timers. */
public record BreathHoldState(boolean active, boolean releaseRequired, long holdRemainingTicks,
                              long cooldownRemainingTicks) implements CustomPacketPayload {
    public static final Type<BreathHoldState> TYPE = new Type<>(MineAssault.id("breath_hold_state"));
    public static final StreamCodec<ByteBuf, BreathHoldState> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, BreathHoldState::active,
            ByteBufCodecs.BOOL, BreathHoldState::releaseRequired,
            ByteBufCodecs.VAR_LONG, BreathHoldState::holdRemainingTicks,
            ByteBufCodecs.VAR_LONG, BreathHoldState::cooldownRemainingTicks,
            BreathHoldState::new);

    public BreathHoldState {
        holdRemainingTicks = Math.max(0, holdRemainingTicks);
        cooldownRemainingTicks = Math.max(0, cooldownRemainingTicks);
    }

    @Override
    public Type<BreathHoldState> type() {
        return TYPE;
    }
}
