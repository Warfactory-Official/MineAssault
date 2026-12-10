package com.wf.mineassault.aim;

import com.wf.mineassault.pack.ServerConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** Server sway coefficients ({@link ServerConfig}), synced; see {@link Sway#amplitude} and {@link Sway#gun}. */
public record SwayTuning(float scale, float loadGain, float fatigueGain, float gunMassGain, float gunLengthGain) {
    public static final SwayTuning DEFAULT = new SwayTuning(1, 0.8F, 1.5F, 0.35F, 0.5F);
    public static final StreamCodec<ByteBuf, SwayTuning> CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, SwayTuning::scale,
            ByteBufCodecs.FLOAT, SwayTuning::loadGain,
            ByteBufCodecs.FLOAT, SwayTuning::fatigueGain,
            ByteBufCodecs.FLOAT, SwayTuning::gunMassGain,
            ByteBufCodecs.FLOAT, SwayTuning::gunLengthGain,
            SwayTuning::new);

    public static SwayTuning server() {
        return new SwayTuning(ServerConfig.SWAY_SCALE.get().floatValue(), ServerConfig.SWAY_LOAD_GAIN.get().floatValue(),
                ServerConfig.SWAY_FATIGUE_GAIN.get().floatValue(), ServerConfig.SWAY_GUN_MASS_GAIN.get().floatValue(),
                ServerConfig.SWAY_GUN_LENGTH_GAIN.get().floatValue());
    }
}
