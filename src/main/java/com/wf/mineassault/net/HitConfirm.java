package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C to a shooter: its round hurt a living entity this tick; strongest kind of the tick ({@code ServerHits}). */
public record HitConfirm(Kind kind) implements CustomPacketPayload {
    public static final Type<HitConfirm> TYPE = new Type<>(MineAssault.id("hit_confirm"));
    static final StreamCodec<ByteBuf, HitConfirm> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> Kind.values()[i], Kind::ordinal), HitConfirm::kind,
            HitConfirm::new);

    /** Ascending strength. */
    public enum Kind {
        HIT, HEAD, KILL
    }

    @Override
    public Type<HitConfirm> type() {
        return TYPE;
    }
}
