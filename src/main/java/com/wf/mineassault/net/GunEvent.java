package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.RoundDef;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * S2C to a shooter's trackers (the shooter only for {@code BELT_LINK}, a co-op step it never commanded): a shot
 * ({@code FIRE} / {@code FIRE_LAST}) or a timed-action step started server-side. Third-person body clip, muzzle FX,
 * action sounds. Fire sounds travel as {@link GunSound}.
 * {@code stamp} = AHF history key of the server tick (played at the tracker's view tick, as stance updates).
 * {@code casing}: fired round's case ({@code NONE} for actions).
 */
public record GunEvent(int entity, GunAction action, long stamp, RoundDef.Casing casing)
        implements CustomPacketPayload {
    public static final Type<GunEvent> TYPE = new Type<>(MineAssault.id("gun_event"));
    static final StreamCodec<ByteBuf, GunEvent> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, GunEvent::entity,
            ByteBufCodecs.idMapper(i -> GunAction.values()[i], GunAction::ordinal), GunEvent::action,
            ByteBufCodecs.VAR_LONG, GunEvent::stamp,
            ByteBufCodecs.idMapper(i -> RoundDef.Casing.values()[i], RoundDef.Casing::ordinal), GunEvent::casing,
            GunEvent::new);

    @Override
    public Type<GunEvent> type() {
        return TYPE;
    }
}
