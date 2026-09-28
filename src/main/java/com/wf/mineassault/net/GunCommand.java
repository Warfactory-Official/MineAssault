package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunActions;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** C2S: start a timed action on the held gun. {@code magSlot < 0} => server picks. */
public record GunCommand(GunActions.Kind kind, int magSlot) implements CustomPacketPayload {
    public static final Type<GunCommand> TYPE = new Type<>(MineAssault.id("gun_command"));
    static final StreamCodec<ByteBuf, GunCommand> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> GunActions.Kind.values()[i], GunActions.Kind::ordinal), GunCommand::kind,
            ByteBufCodecs.VAR_INT, GunCommand::magSlot, GunCommand::new);

    @Override
    public Type<GunCommand> type() {
        return TYPE;
    }
}
