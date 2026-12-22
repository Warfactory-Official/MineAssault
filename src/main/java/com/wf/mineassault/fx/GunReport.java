package com.wf.mineassault.fx;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.audio.api.Report;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C: muzzle report of an unsuppressed shot, past {@link GunSound}'s ranges too. {@code shooter} / {@code stamp}: {@link GunSound}. */
public record GunReport(int shooter, Report report, boolean tail, double x, double y, double z, long stamp)
        implements CustomPacketPayload {
    public static final Type<GunReport> TYPE = new Type<>(MineAssault.id("gun_report"));
    static final StreamCodec<ByteBuf, GunReport> CODEC = StreamCodec.of(GunReport::write, GunReport::read);

    private static void write(ByteBuf b, GunReport r) {
        ByteBufCodecs.VAR_INT.encode(b, r.shooter);
        Report.STREAM_CODEC.encode(b, r.report);
        b.writeBoolean(r.tail);
        b.writeDouble(r.x);
        b.writeDouble(r.y);
        b.writeDouble(r.z);
        ByteBufCodecs.VAR_LONG.encode(b, r.stamp);
    }

    private static GunReport read(ByteBuf b) {
        return new GunReport(ByteBufCodecs.VAR_INT.decode(b), Report.STREAM_CODEC.decode(b), b.readBoolean(),
                b.readDouble(), b.readDouble(), b.readDouble(), ByteBufCodecs.VAR_LONG.decode(b));
    }

    @Override
    public Type<GunReport> type() {
        return TYPE;
    }
}
