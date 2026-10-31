package com.wf.mineassault.guided;

import com.wf.mineassault.guided.gametest.GuidedGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.fire.ShotModes;
import com.wf.mineassault.guided.client.GuidedClient;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/** Guided launchers: seeker lock, WFLib missiles. */
public final class GuidedSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "guided";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "fire");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, GuidedGameTest.class);
        if (GameTestSetup.active()) {
            GuidedGameTest.setup();
        }
        ShotModes.MODES.register(ShotModes.GUIDED, new ShotModes.Mode() {
            @Nullable
            @Override
            public Entity lock(ServerPlayer p, GunDef def) {
                return GuidedServer.locked(p, def.guided());
            }

            @Override
            public Entity launch(ServerPlayer p, GunDef def, Vec3 origin, Vec3 dir, Vec3 carrier,
                                 @Nullable Entity lock) {
                return GuidedServer.launch(p, def, origin, dir, carrier, lock);
            }
        });
        NeoForge.EVENT_BUS.addListener(GuidedServer::onServerTick);
        NeoForge.EVENT_BUS.addListener(GuidedServer::onLogout);
        NeoForge.EVENT_BUS.addListener(GuidedServer::onServerStopped);
        modBus.addListener(GuidedSystem::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("guided-15").playToClient(GuidedLock.TYPE, GuidedLock.CODEC, (a, ctx) -> GuidedClient.onLock(a));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        GuidedClient.register();
    }
}
