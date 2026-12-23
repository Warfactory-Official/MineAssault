package com.wf.mineassault.fx;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.wflib.ammo.api.AmmoCodecs;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * S2C to a shooter's trackers and the shooter: a shot
 * ({@code FIRE} / {@code FIRE_LAST}) or a timed-action step started server-side. Third-person body clip, muzzle FX,
 * action sounds. Fire sounds travel as {@link GunSound}. The shooter's live client plays only {@code BELT_LINK} (a
 * co-op step it never commanded) and drops the rest, having predicted them; its Flashback recording keeps them, and
 * a replay plays them as any tracker would.
 * {@code stamp} = AHF history key of the server tick (played at the tracker's view tick, as stance updates).
 * {@code round}: fired variant (its case ejected); {@code CHARGE} of its own: the live round it throws out; empty for
 * other actions.
 */
public record GunEvent(int entity, GunAction action, long stamp, Optional<ResourceLocation> round)
        implements CustomPacketPayload {
    public static final Type<GunEvent> TYPE = new Type<>(MineAssault.id("gun_event"));
    static final StreamCodec<ByteBuf, GunEvent> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, GunEvent::entity,
            ByteBufCodecs.idMapper(i -> GunAction.values()[i], GunAction::ordinal), GunEvent::action,
            ByteBufCodecs.VAR_LONG, GunEvent::stamp,
            ByteBufCodecs.optional(AmmoCodecs.VARIANT_STREAM), GunEvent::round,
            GunEvent::new);

    @Override
    public Type<GunEvent> type() {
        return TYPE;
    }
}
