package com.wf.mineassault.aim;

import com.wf.mineassault.aim.gametest.WeightGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.fire.ServerFire;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import com.wf.mineassault.MineAssaultSystem;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

import java.util.Set;

/** ADS, sway, breath hold, sight control; fatigue / hands from WFWeight and WFMedical when loaded. */
public final class AimSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "aim";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "attach", "wflib:sway");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, WeightGameTest.class);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(() -> {
            if (ModList.get().isLoaded("wfweight")) {
                WFWeightCompat.register();
            }
            Medical.bind();
        }));
        modBus.addListener(AimSystem::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("aim-15");
        r.playToServer(BreathHoldCommand.TYPE, BreathHoldCommand.CODEC,
                (command, ctx) -> ServerFire.breathHold((ServerPlayer) ctx.player(), command.pressed()));
        r.playToClient(BreathHoldState.TYPE, BreathHoldState.CODEC, (a, ctx) -> LocalGun.onBreathHoldState(a));
        r.playToClient(SpreadKey.TYPE, SpreadKey.CODEC, (a, ctx) -> LocalGun.onSpreadKey(a));
    }
}
