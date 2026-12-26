package com.wf.mineassault.fire;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.fire.debug.FireCommands;
import com.wf.mineassault.fire.gametest.FireGameTest;
import com.wf.mineassault.fire.gametest.MechanicsGameTest;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.wflib.core.api.WFSystems;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Set;

/** Server shot validation and launch. */
public final class FireSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "fire";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "aim", "attach", "wflib:barrel", "wflib:sway");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, FireGameTest.class, MechanicsGameTest.class);
        if (GameTestSetup.active()) {
            WFSystems.require(MineAssault.MOD_ID, "wflib:probe");
            FireGameTest.setup();
            MechanicsGameTest.setup();
        }
        NeoForge.EVENT_BUS.addListener(ServerFire::onServerTick);
        NeoForge.EVENT_BUS.addListener(ServerFire::onLogout);
        NeoForge.EVENT_BUS.addListener(ServerFire::onServerStopped);
        NeoForge.EVENT_BUS.addListener(FireCommands::onRegister);
        modBus.addListener(FireSystem::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("fire-18");
        // Arrival time: a stalled main thread must not age the client clock.
        PayloadRegistrar arrival = r.executesOn(HandlerThread.NETWORK);
        arrival.playToServer(FireShot.TYPE, FireShot.CODEC, (f, ctx) -> {
            long now = System.nanoTime();
            ctx.enqueueWork(() -> ServerFire.handle((ServerPlayer) ctx.player(), f, now));
        });
        arrival.playToServer(TriggerInput.TYPE, TriggerInput.CODEC, (t, ctx) -> {
            long now = System.nanoTime();
            ctx.enqueueWork(() -> ServerFire.trigger((ServerPlayer) ctx.player(), t, now));
        });
        r.playToServer(AltFeature.TYPE, AltFeature.CODEC,
                (a, ctx) -> ServerFire.altFeature((ServerPlayer) ctx.player()));
        r.playToClient(ShotAck.Batch.TYPE, ShotAck.Batch.CODEC, (a, ctx) -> LocalGun.onAck(a));
    }
}
