package com.wf.mineassault.fire;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * C2S: shots fired in client tick {@code clientTick}; shot {@code i} has seq {@code seq + i}, seqs contiguous across
 * packets. {@code viewTick}: client level time minus its interpolation delay (lag-comp view). {@code alt}: alt-fire
 * shots ({@code Mechanics.altFire}).
 */
public record FireShot(int seq, long clientTick, long viewTick, List<Shot> shots, boolean alt)
        implements CustomPacketPayload {
    public static final Type<FireShot> TYPE = new Type<>(MineAssault.id("fire"));
    public static final int MAX_SHOTS = 16;

    /**
     * {@code subTick} in [0, 1) after {@code clientTick}; {@code d*}: weapon offset from the camera, degrees;
     * {@code o*}: muzzle from the eye, world axes, blocks; {@code sight*}: transient angular sight flex, degrees;
     * {@code cone}: spread half-angle the client predicted with, degrees (server clamps to its ADS band);
     * {@code turn*}: drawn barrel off the weapon offset (carry poses, animation), degrees
     * right / up of it ({@link ShotRules#barrel}, {@link #bounded}).
     */
    public record Shot(float subTick, float dYaw, float dPitch, float ox, float oy, float oz,
                       float sightYaw, float sightPitch, float cone, float turnYaw, float turnPitch) {
        static final StreamCodec<ByteBuf, Shot> CODEC = StreamCodec.of((b, s) -> {
            b.writeFloat(s.subTick).writeFloat(s.dYaw).writeFloat(s.dPitch)
                    .writeFloat(s.ox).writeFloat(s.oy).writeFloat(s.oz)
                    .writeFloat(s.sightYaw).writeFloat(s.sightPitch).writeFloat(s.cone)
                    .writeFloat(s.turnYaw).writeFloat(s.turnPitch);
        }, b -> new Shot(b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat()));

        public Shot(float subTick, float dYaw, float dPitch, float ox, float oy, float oz) {
            this(subTick, dYaw, dPitch, ox, oy, oz, 0, 0, 0);
        }

        public Shot(float subTick, float dYaw, float dPitch, float ox, float oy, float oz, float sightYaw,
                    float sightPitch, float cone) {
            this(subTick, dYaw, dPitch, ox, oy, oz, sightYaw, sightPitch, cone, 0, 0);
        }

        /** World barrel direction, unit, for a camera at {@code xRot}, {@code yRot}. */
        public Vec3 barrel(float xRot, float yRot) {
            return ShotRules.barrel(xRot + dPitch, yRot + dYaw, turnYaw, turnPitch);
        }

        public float turnDeg() {
            return (float) Math.hypot(turnYaw, turnPitch);
        }

        /** Turn shortened to {@code maxDeg}. */
        public Shot bounded(float maxDeg) {
            float deg = turnDeg();
            if (deg <= maxDeg) {
                return this;
            }
            float k = maxDeg / deg;
            return new Shot(subTick, dYaw, dPitch, ox, oy, oz, sightYaw, sightPitch, cone, turnYaw * k, turnPitch * k);
        }

        public boolean finite() {
            return subTick >= 0 && subTick < 1 && Float.isFinite(dYaw) && Float.isFinite(dPitch) && Float.isFinite(ox)
                    && Float.isFinite(oy) && Float.isFinite(oz) && Float.isFinite(sightYaw)
                    && Float.isFinite(sightPitch) && Math.abs(sightYaw) <= SightDynamics.MAX_DEG
                    && Math.abs(sightPitch) <= SightDynamics.MAX_DEG && cone >= 0 && cone < 90
                    && Float.isFinite(turnYaw) && Float.isFinite(turnPitch);
        }
    }

    public static final StreamCodec<ByteBuf, FireShot> CODEC = StreamCodec.of(FireShot::write, FireShot::read);

    public FireShot {
        if (shots.isEmpty() || shots.size() > MAX_SHOTS) {
            throw new IllegalArgumentException("shots " + shots.size());
        }
        shots = List.copyOf(shots);
    }

    public FireShot(int seq, long clientTick, long viewTick, List<Shot> shots) {
        this(seq, clientTick, viewTick, shots, false);
    }

    /** Every shot {@link Shot#bounded}. */
    public FireShot bounded(float maxDeg) {
        return shots.stream().allMatch(s -> s.turnDeg() <= maxDeg) ? this
                : new FireShot(seq, clientTick, viewTick, shots.stream().map(s -> s.bounded(maxDeg)).toList(), alt);
    }

    private static void write(ByteBuf b, FireShot f) {
        ByteBufCodecs.VAR_INT.encode(b, f.seq);
        ByteBufCodecs.VAR_LONG.encode(b, f.clientTick);
        ByteBufCodecs.VAR_LONG.encode(b, f.viewTick);
        ByteBufCodecs.VAR_INT.encode(b, f.shots.size());
        f.shots.forEach(s -> Shot.CODEC.encode(b, s));
        b.writeBoolean(f.alt);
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
        return new FireShot(seq, clientTick, viewTick, shots, b.readBoolean());
    }

    @Override
    public Type<FireShot> type() {
        return TYPE;
    }
}
