package com.wf.mineassault.fire;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * C2S trigger state at client tick {@code clientTick}: on every edge of a trigger whose shots wait on it (pull, charge,
 * windup), and every tick while a held delivery's trigger is down. {@code alt}: the alt-fire trigger. {@code d*}:
 * weapon offset from the camera, deg; {@code o*}: muzzle from the eye, blocks; {@code turn*} (as {@link FireShot.Shot}).
 */
/** {@code viewTick}: the server tick the client is drawing ({@link FireShot#viewTick}), for lag-compensated held hits. */
public record TriggerInput(boolean alt, boolean down, long clientTick, float dYaw, float dPitch, float ox, float oy,
                           float oz, float turnYaw, float turnPitch, long viewTick) implements CustomPacketPayload {
    public static final Type<TriggerInput> TYPE = new Type<>(MineAssault.id("trigger"));
    public static final StreamCodec<ByteBuf, TriggerInput> CODEC = StreamCodec.of((b, t) -> {
        b.writeByte((t.alt ? 1 : 0) | (t.down ? 2 : 0));
        ByteBufCodecs.VAR_LONG.encode(b, t.clientTick);
        b.writeFloat(t.dYaw).writeFloat(t.dPitch).writeFloat(t.ox).writeFloat(t.oy).writeFloat(t.oz)
                .writeFloat(t.turnYaw).writeFloat(t.turnPitch);
        ByteBufCodecs.VAR_LONG.encode(b, t.viewTick);
    }, b -> {
        int flags = b.readByte();
        return new TriggerInput((flags & 1) != 0, (flags & 2) != 0, ByteBufCodecs.VAR_LONG.decode(b), b.readFloat(),
                b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(),
                ByteBufCodecs.VAR_LONG.decode(b));
    });

    public TriggerInput(boolean alt, boolean down, long clientTick, float dYaw, float dPitch, float ox, float oy,
                        float oz, long viewTick) {
        this(alt, down, clientTick, dYaw, dPitch, ox, oy, oz, 0, 0, viewTick);
    }

    public boolean finite() {
        return Float.isFinite(dYaw) && Float.isFinite(dPitch) && Float.isFinite(ox) && Float.isFinite(oy)
                && Float.isFinite(oz) && Float.isFinite(turnYaw) && Float.isFinite(turnPitch);
    }

    public FireShot.Shot aim() {
        return new FireShot.Shot(0, dYaw, dPitch, ox, oy, oz, 0, 0, 0, turnYaw, turnPitch);
    }

    @Override
    public Type<TriggerInput> type() {
        return TYPE;
    }
}
