package com.wf.mineassault.anim;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.MineAssaultSystem;
import com.wf.mineassault.anim.client.AnimClient;
import com.wf.mineassault.anim.gametest.RigBench;
import com.wf.mineassault.anim.gametest.ThirdPersonGameTest;
import com.wf.mineassault.pack.gametest.GameTestSetup;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;

import java.util.Set;

/** Gun animation, third-person body poses (AHF), hand constraints. */
public final class AnimSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "anim";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "attach");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
        GameTestSetup.tests(modBus, RigBench.class, ThirdPersonGameTest.class);
        PoseSets.register(MineAssault.content().poseSets());
    }

    @Override
    public void registerClient(IEventBus modBus) {
        AnimClient.register(modBus);
    }
}
