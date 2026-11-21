package com.wf.mineassault.camera;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Camera payloads. */
public final class CameraPayloads {
    private CameraPayloads() {
    }

    /** C2S: the shutter button, at the lens's current zoom (FOV divisor). */
    public record Fire(float zoom) implements CustomPacketPayload {
        public static final Type<Fire> TYPE = new Type<>(MineAssault.id("camera_fire"));
        static final StreamCodec<ByteBuf, Fire> CODEC = StreamCodec.composite(ByteBufCodecs.FLOAT, Fire::zoom,
                Fire::new);

        @Override
        public Type<Fire> type() {
            return TYPE;
        }
    }
}
