package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.pack.def.Slot;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * C2S: change the held gun's attachments or sight settings.
 * <pre>
 * FIT       path, a = inventory slot (-1 offhand), b = notch
 * REMOVE    path
 * SLIDE     path, a = notch
 * SIGHT     a = index in Sights.list
 * ZERO      path (empty = iron), a = zero index
 * MAGNIFIER a = 1 up / 0 down
 * </pre>
 */
public record GunTune(Op op, List<Slot> path, int a, int b) implements CustomPacketPayload {
    public enum Op {FIT, REMOVE, SLIDE, SIGHT, ZERO, MAGNIFIER}

    public static final Type<GunTune> TYPE = new Type<>(MineAssault.id("gun_tune"));
    static final StreamCodec<ByteBuf, GunTune> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> Op.values()[i], Op::ordinal), GunTune::op,
            ByteBufCodecs.idMapper(i -> Slot.values()[i], Slot::ordinal).apply(ByteBufCodecs.list(Tree.MAX_DEPTH)),
            GunTune::path,
            ByteBufCodecs.VAR_INT, GunTune::a,
            ByteBufCodecs.VAR_INT, GunTune::b,
            GunTune::new);

    public GunTune {
        path = List.copyOf(path);
    }

    @Override
    public Type<GunTune> type() {
        return TYPE;
    }
}
