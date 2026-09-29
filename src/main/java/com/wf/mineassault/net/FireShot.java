package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;

/**
 * C2S: shots fired in client tick {@code clientTick}; shot {@code i} has seq {@code seq + i}, seqs contiguous across
 * packets. {@code viewTick}: client level time minus its interpolation delay (lag-comp view).
 */
public record FireShot(int seq, long clientTick, long viewTick, List<Shot> shots) implements CustomPacketPayload {
    public static final Type<FireShot> TYPE = new Type<>(MineAssault.id("fire"));
    public static final int MAX_SHOTS = 16;

    /**
     * {@code subTick} in [0, 1) after {@code clientTick}; {@code d*}: weapon offset from the camera, degrees;
     * {@code o*}: muzzle from the eye, world axes, blocks.
     */
    public record Shot(float subTick, float dYaw, float dPitch, float ox, float oy, float oz) {
        static final StreamCodec<ByteBuf, Shot> CODEC = StreamCodec.composite(ByteBufCodecs.FLOAT, Shot::subTick,
                ByteBufCodecs.FLOAT, Shot::dYaw, ByteBufCodecs.FLOAT, Shot::dPitch, ByteBufCodecs.FLOAT, Shot::ox,
                ByteBufCodecs.FLOAT, Shot::oy, ByteBufCodecs.FLOAT, Shot::oz, Shot::new);

        public boolean finite() {
            return subTick >= 0 && subTick < 1 && Float.isFinite(dYaw) && Float.isFinite(dPitch) && Float.isFinite(ox)
                    && Float.isFinite(oy) && Float.isFinite(oz);
        }
    }

    public static final StreamCodec<ByteBuf, FireShot> CODEC = StreamCodec.of(FireShot::write, FireShot::read);

    public FireShot {
        if (shots.isEmpty() || shots.size() > MAX_SHOTS) {
            throw new IllegalArgumentException("shots " + shots.size());
        }
        shots = List.copyOf(shots);
    }

    private static void write(ByteBuf b, FireShot f) {
        ByteBufCodecs.VAR_INT.encode(b, f.seq);
        ByteBufCodecs.VAR_LONG.encode(b, f.clientTick);
        ByteBufCodecs.VAR_LONG.encode(b, f.viewTick);
        ByteBufCodecs.VAR_INT.encode(b, f.shots.size());
        f.shots.forEach(s -> Shot.CODEC.encode(b, s));
    }

    private static FireShot read(ByteBuf b) {
        int seq = ByteBufCodecs.VAR_INT.decode(b);
        long clientTick = ByteBufCodecs.VAR_LONG.decode(b);
        long viewTick = ByteBufCodecs.VAR_LONG.decode(b);
        int n = ByteBufCodecs.VAR_INT.decode(b);
        if (n < 1 || n > MAX_SHOTS) {
            throw new DecoderException("fire: " + n + " shots");
        }
        List<Shot> shots = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            shots.add(Shot.CODEC.decode(b));
        }
        return new FireShot(seq, clientTick, viewTick, shots);
    }

    @Override
    public Type<FireShot> type() {
        return TYPE;
    }
}
