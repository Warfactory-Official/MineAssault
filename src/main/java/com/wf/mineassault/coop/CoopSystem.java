package com.wf.mineassault.coop;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.coop.client.CoopProbe;
import com.wf.mineassault.coop.debug.CoopCommands;
import com.wf.mineassault.coop.gametest.BarrelGameTest;
import com.wf.mineassault.coop.gametest.CoopFireGameTest;
import com.wf.mineassault.coop.gametest.CoopGameTest;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.view.HelpingHands;
import com.wf.mineassault.view.SocketObservers;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Set;

/** Co-op reload and barrel change by an assistant (WFLib probe actions). */
public final class CoopSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "coop";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "fx", "view", "wflib:barrel", "wflib:magazine", "wflib:probe");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        modBus.addListener(RegisterPayloadHandlersEvent.class, e -> e.registrar("coop-1")
                .playToClient(CoopHands.TYPE, CoopHands.CODEC, (m, ctx) -> HelpingHands.accept(m.assistant(), m.gunner(), m.ticks())));
        GameTestSetup.tests(modBus, BarrelGameTest.class, CoopGameTest.class, CoopFireGameTest.class);
        Gates.OTHERS.register(MineAssault.id("coop_barrel"), 0, CoopBarrel::changing);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(() -> {
            CoopReload.register();
            CoopBarrel.register();
        }));
        NeoForge.EVENT_BUS.addListener(CoopReload::onDamage);
        NeoForge.EVENT_BUS.addListener(CoopReload::onServerTick);
        NeoForge.EVENT_BUS.addListener(CoopReload::onServerStopped);
        NeoForge.EVENT_BUS.addListener(CoopBarrel::onServerTick);
        NeoForge.EVENT_BUS.addListener(CoopBarrel::onServerStopped);
        NeoForge.EVENT_BUS.addListener(CoopCommands::onRegister);
    }

    @Override
    public void registerClient(IEventBus modBus) {
        modBus.addListener(FMLClientSetupEvent.class, e -> e.enqueueWork(() -> {
            CoopProbe.register();
            SocketObservers.OBSERVERS.register(MineAssault.id("coop_probe"), 0, CoopProbe::drawn);
        }));
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> HelpingHands.clear());
    }
}
