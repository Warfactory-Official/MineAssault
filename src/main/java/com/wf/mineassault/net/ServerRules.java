package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.ServerConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** S2C server config the client obeys: on login and on every server config (re)load. */
public record ServerRules(boolean hipCrosshair) implements CustomPacketPayload {
    public static final Type<ServerRules> TYPE = new Type<>(MineAssault.id("server_rules"));
    public static final StreamCodec<ByteBuf, ServerRules> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, ServerRules::hipCrosshair, ServerRules::new);

    public static ServerRules current() {
        return new ServerRules(ServerConfig.HIP_CROSSHAIR.get());
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            PacketDistributor.sendToPlayer(p, current());
        }
    }

    public static void onConfig(ModConfigEvent.Reloading e) {
        if (e.getConfig().getType() == ModConfig.Type.SERVER && e.getConfig().getSpec() == ServerConfig.SPEC
                && ServerLifecycleHooks.getCurrentServer() != null) {
            PacketDistributor.sendToAllPlayers(current());
        }
    }

    @Override
    public Type<ServerRules> type() {
        return TYPE;
    }
}
