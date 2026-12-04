package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * S2C: server verdict on a {@link GunCommand}, or {@code CANCELLED} (co-op belt link on the holder ended unfinished);
 * anything but STARTED / DONE => the client cancels its clip.
 */
public record GunActionResult(GunActions.Kind kind, GunActions.Result result) implements CustomPacketPayload {
    public static final Type<GunActionResult> TYPE = new Type<>(MineAssault.id("gun_action_result"));
    static final StreamCodec<ByteBuf, GunActionResult> CODEC = StreamCodec.composite(
            ByteBufCodecs.idMapper(i -> GunActions.Kind.values()[i], GunActions.Kind::ordinal), GunActionResult::kind,
            ByteBufCodecs.idMapper(i -> GunActions.Result.values()[i], GunActions.Result::ordinal),
            GunActionResult::result, GunActionResult::new);

    public boolean ok() {
        return result == GunActions.Result.STARTED || result == GunActions.Result.DONE
                || result == GunActions.Result.STOPPING;
    }

    @Override
    public Type<GunActionResult> type() {
        return TYPE;
    }
}
