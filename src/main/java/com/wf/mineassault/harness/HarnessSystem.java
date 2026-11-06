package com.wf.mineassault.harness;

import com.wf.mineassault.MineAssaultSystem;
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
        return Set.of("anim", "fx", "view", "fire", "gun", "pack", "grenade");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        NeoForge.EVENT_BUS.addListener(RigProbe::onServerTick);
        NeoForge.EVENT_BUS.addListener(HarnessBots::onServerTick);
        NeoForge.EVENT_BUS.addListener(HarnessBots::onGunshot);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, HarnessBots::onGrenadeSound);
    }

    @Override
    public void registerClient(IEventBus modBus) {
        HarnessClient.register();
    }
}
