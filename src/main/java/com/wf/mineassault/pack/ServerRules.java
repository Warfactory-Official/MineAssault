package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.aim.SwayTuning;
import com.wf.mineassault.pack.api.event.ServerRulesEvent;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.codec.NeoForgeStreamCodecs;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** S2C server config the client obeys: on login and on every server config (re)load. */
public record ServerRules(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                          long breathHoldOverrunCooldownTicks, float breathHoldMinStamina,
                          boolean autoCycle, boolean manualCharge, boolean durability, float magLoadSeconds,
                          SwayTuning sway)
        implements CustomPacketPayload {
    public static final Type<ServerRules> TYPE = new Type<>(MineAssault.id("server_rules"));
    public static final StreamCodec<ByteBuf, ServerRules> CODEC = NeoForgeStreamCodecs.composite(
            ByteBufCodecs.BOOL, ServerRules::hipCrosshair,
            ByteBufCodecs.FLOAT, ServerRules::turnInertiaMultiplier,
            ByteBufCodecs.VAR_LONG, ServerRules::breathHoldLimitTicks,
            ByteBufCodecs.VAR_LONG, ServerRules::breathHoldOverrunCooldownTicks,
            ByteBufCodecs.FLOAT, ServerRules::breathHoldMinStamina,
            ByteBufCodecs.VAR_INT, r -> (r.autoCycle ? 1 : 0) | (r.durability ? 2 : 0) | (r.manualCharge ? 4 : 0),
            StreamCodec.composite(ByteBufCodecs.FLOAT, Tail::magLoadSeconds, SwayTuning.CODEC, Tail::sway, Tail::new),
            r -> new Tail(r.magLoadSeconds, r.sway),
            (hip, inertia, limit, cooldown, stamina, flags, tail) -> new ServerRules(hip, inertia, limit, cooldown,
                    stamina, (flags & 1) != 0, (flags & 4) != 0, (flags & 2) != 0, tail.magLoadSeconds,
                    tail.sway));

    /** {@link NeoForgeStreamCodecs#composite} caps at 7 fields. */
    private record Tail(float magLoadSeconds, SwayTuning sway) {
    }

    public ServerRules(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                       long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                       boolean manualCharge) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, manualCharge, true, (float) ServerConfig.DEFAULT_MAG_LOAD_SECONDS,
                SwayTuning.DEFAULT);
    }

    public ServerRules(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                       long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, false);
    }

    public ServerRules(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                       long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                       boolean durability, float magLoadSeconds, SwayTuning sway) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, false, durability, magLoadSeconds, sway);
    }

    public ServerRules(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                       long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                       boolean durability, float magLoadSeconds, SwayTuning sway, boolean manualCharge) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, manualCharge, durability, magLoadSeconds, sway);
    }

    public ServerRules(boolean hipCrosshair, float turnInertiaMultiplier) {
        this(hipCrosshair, turnInertiaMultiplier, BreathHoldTime.DEFAULT_LIMIT_TICKS,
                BreathHoldTime.DEFAULT_OVERRUN_COOLDOWN_TICKS, 0.30F, true);
    }

    public ServerRules(boolean hipCrosshair) {
        this(hipCrosshair, (float) ServerConfig.DEFAULT_TURN_INERTIA_MULTIPLIER);
    }

    public static ServerRules current() {
        return new ServerRules(ServerConfig.HIP_CROSSHAIR.get(),
                ServerConfig.TURN_INERTIA_MULTIPLIER.get().floatValue(),
                BreathHoldTime.parseTicks(ServerConfig.BREATH_HOLD_TIME.get(), false),
                BreathHoldTime.parseTicks(ServerConfig.BREATH_HOLD_OVERRUN_COOLDOWN.get(), true),
                ServerConfig.BREATH_HOLD_MIN_STAMINA.get().floatValue(),
                ServerConfig.CYCLE_ACTION.get() == ServerConfig.Cycle.AUTOMATIC, ServerConfig.MANUAL_CHARGE.get(),
                ServerConfig.DURABILITY.get(), ServerConfig.MAG_LOAD_SECONDS.get().floatValue(), SwayTuning.server());
    }

    public ServerRulesEvent event() {
        return new ServerRulesEvent(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks,
                breathHoldOverrunCooldownTicks, breathHoldMinStamina, autoCycle, manualCharge, durability,
                magLoadSeconds, sway);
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
