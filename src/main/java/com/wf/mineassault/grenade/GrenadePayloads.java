package com.wf.mineassault.grenade;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Grenade handling payloads. */
public final class GrenadePayloads {
    private GrenadePayloads() {
    }

    /** C2S: one step of the hand state machine. */
    public record Command(GrenadeHandling.Command command) implements CustomPacketPayload {
        public static final Type<Command> TYPE = new Type<>(MineAssault.id("grenade_command"));
        static final StreamCodec<ByteBuf, Command> CODEC = StreamCodec.composite(
                ByteBufCodecs.idMapper(i -> GrenadeHandling.Command.VALUES[i], GrenadeHandling.Command::ordinal),
                Command::command, Command::new);

        @Override
        public Type<Command> type() {
            return TYPE;
        }
    }

    /** S2C: authoritative hand state after a command or a server-side change. */
    public record Sync(GrenadeHandling.State state, int fuseLeft) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(MineAssault.id("grenade_sync"));
        static final StreamCodec<ByteBuf, Sync> CODEC = StreamCodec.composite(
                ByteBufCodecs.idMapper(i -> GrenadeHandling.State.VALUES[i], GrenadeHandling.State::ordinal),
                Sync::state, ByteBufCodecs.VAR_INT, Sync::fuseLeft, Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }

    /** S2C to trackers: {@code entity}'s third-person grenade body change; {@code stamp} as {@link GunEvent}'s. */
    public record Body(int entity, GrenadePoses.Move move, boolean cocked, long stamp) implements CustomPacketPayload {
        public static final Type<Body> TYPE = new Type<>(MineAssault.id("grenade_body"));
        static final StreamCodec<ByteBuf, Body> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Body::entity,
                ByteBufCodecs.idMapper(i -> GrenadePoses.Move.values()[i], GrenadePoses.Move::ordinal), Body::move,
                ByteBufCodecs.BOOL, Body::cocked,
                ByteBufCodecs.VAR_LONG, Body::stamp,
                Body::new);

        @Override
        public Type<Body> type() {
            return TYPE;
        }
    }
}
