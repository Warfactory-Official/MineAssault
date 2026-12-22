package com.wf.mineassault.fx;

import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.fx.client.FxClient;
import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.fx.gametest.FxGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Set;

/** Shot / hit effects: server events, client muzzle, impacts, audio, lights, lasers. */
public final class FxSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "fx";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "attach", "anim", "wflib:barrel", "wflib:suppression");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, FxGameTest.class);
        NeoForge.EVENT_BUS.addListener(ServerHits::onDamage);
        NeoForge.EVENT_BUS.addListener(ServerHits::onServerTick);
        modBus.addListener(FxSystem::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("fx-16");
        r.playToClient(GunEvent.TYPE, GunEvent.CODEC, (a, ctx) -> GunFx.onEvent(a));
        r.playToClient(GunSound.TYPE, GunSound.CODEC, (a, ctx) -> GunFx.onSound(a));
        r.playToClient(GunReport.TYPE, GunReport.CODEC, (a, ctx) -> GunFx.onReport(a));
        r.playToClient(HitConfirm.TYPE, HitConfirm.CODEC, (a, ctx) -> GunFx.onHit(a));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        FxClient.register(modBus);
    }
}
