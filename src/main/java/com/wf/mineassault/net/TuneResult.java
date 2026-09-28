package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.Fit;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.Optional;

/** S2C: verdict on a {@link GunTune}; empty refusal = applied. */
public record TuneResult(GunTune.Op op, Optional<Fit.Refusal> refusal) implements CustomPacketPayload {
    public static final Type<TuneResult> TYPE = new Type<>(MineAssault.id("tune_result"));
    static final StreamCodec<ByteBuf, TuneResult> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> GunTune.Op.values()[i], GunTune.Op::ordinal), TuneResult::op,
            ByteBufCodecs.optional(ByteBufCodecs.idMapper(i -> Fit.Refusal.values()[i], Fit.Refusal::ordinal)),
            TuneResult::refusal, TuneResult::new);

    @Override
    public Type<TuneResult> type() {
        return TYPE;
    }
}
