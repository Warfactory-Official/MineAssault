package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C: another player's gun sound at a point. Not a vanilla sound packet: vanilla folds reach into volume
 * ({@code max(volume, 1) * 16}, loudness clamped to 1), so a pack volume below 1 shortened the reach; here the
 * client's instance attenuates over {@code range} at {@code volume}. {@code stamp} as {@link GunEvent}'s.
 * {@code shooter}: entity id. The shooter gets one too, which its live client drops (it played the shot itself); a
 * Flashback recording of that client keeps it, and a replay has no prediction to play it.
 */
public record GunSound(int shooter, ResourceLocation event, double x, double y, double z, float volume, float pitch, float range,
                       long seed, long stamp) implements CustomPacketPayload {
    public static final Type<GunSound> TYPE = new Type<>(MineAssault.id("gun_sound"));
    static final StreamCodec<ByteBuf, GunSound> CODEC = StreamCodec.of(GunSound::write, GunSound::read);

    private static void write(ByteBuf b, GunSound s) {
        ByteBufCodecs.VAR_INT.encode(b, s.shooter);
        ResourceLocation.STREAM_CODEC.encode(b, s.event);
        b.writeDouble(s.x);
        b.writeDouble(s.y);
        b.writeDouble(s.z);
        b.writeFloat(s.volume);
        b.writeFloat(s.pitch);
        b.writeFloat(s.range);
        b.writeLong(s.seed);
        ByteBufCodecs.VAR_LONG.encode(b, s.stamp);
    }

    private static GunSound read(ByteBuf b) {
        return new GunSound(ByteBufCodecs.VAR_INT.decode(b), ResourceLocation.STREAM_CODEC.decode(b), b.readDouble(), b.readDouble(), b.readDouble(),
                b.readFloat(), b.readFloat(), b.readFloat(), b.readLong(), ByteBufCodecs.VAR_LONG.decode(b));
    }

    @Override
    public Type<GunSound> type() {
        return TYPE;
    }
}
