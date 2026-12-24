package com.wf.mineassault.coop;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C, assistant's trackers + self: {@code assistant}'s hands go to {@code gunner}'s barrel; {@code ticks} 0 => off it. */
public record CoopHands(int assistant, int gunner, int ticks) implements CustomPacketPayload {
    public static final Type<CoopHands> TYPE = new Type<>(MineAssault.id("coop_hands"));
    static final StreamCodec<ByteBuf, CoopHands> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,
            CoopHands::assistant, ByteBufCodecs.VAR_INT, CoopHands::gunner, ByteBufCodecs.VAR_INT, CoopHands::ticks,
            CoopHands::new);

    @Override
    public Type<CoopHands> type() {
        return TYPE;
    }
}
