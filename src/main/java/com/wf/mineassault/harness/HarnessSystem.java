package com.wf.mineassault.harness;

import com.wf.mineassault.MineAssaultSystem;
import com.wf.wflib.soldier.api.SoldierControl;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Set;

/** Test tooling: rig probes, pose traces, MCP bridge; off unless {@code mineassault-systems.toml} turns it on. */
public final class HarnessSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "harness";
    }

    @Override
    public boolean defaultEnabled() {
        return false;
    }

    @Override
    public Set<String> requires() {
        return Set.of("anim", "fx", "view", "fire", "gun", "pack", "grenade", "soldier");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        NeoForge.EVENT_BUS.addListener(RigProbe::onServerTick);
        // Carpet-scripted bots run only in the disposable filming worlds, never in a replay or on a dedicated server.
        if (com.wf.mineassault.soldier.SoldierSystem.soldiers()) SoldierControl.filmingGate(server -> !server.isDedicatedServer() && server != FlashbackBridge.replayServer()
                && server.getWorldData().getLevelName().startsWith("wf_showcase_"));
    }

    @Override
    public void registerClient(IEventBus modBus) {
        HarnessClient.register();
    }
}
