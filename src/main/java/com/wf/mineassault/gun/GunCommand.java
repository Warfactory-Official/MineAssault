package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/** C2S: start a timed action on the held gun. {@code magSlot < 0} => server picks; {@code round}: internal-feed load order. */
public record GunCommand(GunActions.Kind kind, int magSlot, Optional<ResourceLocation> round) implements CustomPacketPayload {
    public static final Type<GunCommand> TYPE = new Type<>(MineAssault.id("gun_command"));
    static final StreamCodec<ByteBuf, GunCommand> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> GunActions.Kind.values()[i], GunActions.Kind::ordinal), GunCommand::kind,
            ByteBufCodecs.VAR_INT, GunCommand::magSlot,
            ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC), GunCommand::round, GunCommand::new);

    @Override
    public Type<GunCommand> type() {
        return TYPE;
    }
}
