package com.wf.mineassault.attach;

import com.wf.mineassault.MineAssault;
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
 * SPAWN     path, a = item registry id, b = notch; infinite materials (creative) only, no item taken
 * REMOVE    path
 * SLIDE     path, a = notch
 * SIGHT     a = index in Sights.list
 * ZERO      path (empty = iron), a = zero index; clears a ranged zero
 * RANGE     path, a = active rangefinder reading, m
 * MAGNIFIER a = 1 up / 0 down
 * SENSOR    path, a = Mount.sensor
 * LIGHT     a = 1 light on / 0 off, b = 1 combined units' lasers off / 0 on (WeaponLight.Mode)
 * UNDER     a = 1 underbarrel weapon armed / 0 host
 * CHEEK     a = ADS eye notch CHEEK -> CHEEK_END
 * RELIEF    path, a = Mount.relief (EyeRelief.STEP_MM steps, signed)
 * GRIP      a = 1 one-hand / 0 two-hand
 * </pre>
 */
public record GunTune(Op op, List<Slot> path, int a, int b) implements CustomPacketPayload {
    public enum Op {FIT, SPAWN, REMOVE, SLIDE, SIGHT, ZERO, MAGNIFIER, SENSOR, RANGE, LIGHT, UNDER, CHEEK, GRIP, RELIEF}

    public static final Type<GunTune> TYPE = new Type<>(MineAssault.id("gun_tune"));
    static final StreamCodec<ByteBuf, GunTune> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> Op.values()[i], Op::ordinal), GunTune::op,
            Slot.STREAM_CODEC.apply(ByteBufCodecs.list(Tree.MAX_DEPTH)),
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
