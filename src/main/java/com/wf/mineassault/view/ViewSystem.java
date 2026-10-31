package com.wf.mineassault.view;

import com.wf.mineassault.MineAssaultSystem;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;

import java.util.Set;

/** Client-only: viewmodel, scopes, reticles, third-person guns, item appearance. */
public final class ViewSystem implements MineAssaultSystem {

    @Override
    public String id() {
        return "view";
    }

    @Override
    public boolean mandatory() {
        return true;
    }

    @Override
    public Set<String> requires() {
        return Set.of("pack", "gun", "attach", "aim", "anim", "fx", "wflib:armor", "wflib:artifact", "wflib:magazine", "wflib:nvg",
                "wflib:sight", "wflib:skin");
    }

    @Override
    public void register(IEventBus modBus, ModContainer container) {
    }

    @Override
    public void registerClient(IEventBus modBus) {
        ViewClient.register(modBus);
    }
}
