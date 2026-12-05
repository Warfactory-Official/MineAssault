package com.wf.mineassault.stance;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.fire.Rests;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import com.wf.mineassault.stance.client.StanceClient;
import com.wf.mineassault.stance.debug.StanceCommands;
import com.wf.mineassault.stance.gametest.StanceFireGameTest;
import com.wf.mineassault.stance.gametest.StanceGameTest;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Set;

/** Posture rules with a gun, rests and bipods. */
public final class StanceSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "stance";
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "attach", "fire");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, StanceGameTest.class, StanceFireGameTest.class);
        Rests.SOLVER.set(MineAssault.MOD_ID, RestLogic::target);
        modBus.addListener(FMLCommonSetupEvent.class, e -> e.enqueueWork(StanceRules::register));
        NeoForge.EVENT_BUS.addListener(StanceRules::onLevelTick);
        NeoForge.EVENT_BUS.addListener(StanceCommands::onRegister);
    }

    @Override
    public void registerClient(IEventBus modBus) {
        StanceClient.register(modBus);
    }
}
