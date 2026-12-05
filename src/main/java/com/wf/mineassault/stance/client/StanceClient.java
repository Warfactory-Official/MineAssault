package com.wf.mineassault.stance.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.client.BipodSurface;
import com.wf.mineassault.gun.client.LookFloor;
import com.wf.mineassault.gun.client.RestKey;
import com.wf.mineassault.gun.client.SeatedSwing;
import com.wf.ahf.stance.AhfStance;
import com.wf.mineassault.stance.BipodAnchor;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code stance}. */
public final class StanceClient {
    private StanceClient() {
    }

    public static void register(IEventBus modBus) {
        SeatedSwing.HOOK.set(MineAssault.MOD_ID, (p, yaw, pitch) -> {
            BipodAnchor.Anchor seated = StanceInput.anchor(p);
            if (seated == null) {
                return false;
            }
            StanceInput.swing(p, seated, yaw, pitch);
            return true;
        });
        RestKey.HOOK.set(MineAssault.MOD_ID, p -> StanceInput.restKey);
        LookFloor.HOOK.set(MineAssault.MOD_ID, p -> StanceInput.lookFloor(p.getData(AhfStance.TYPE)));
        BipodSurface.HOOK.set(MineAssault.MOD_ID, p -> {
            BipodAnchor.Anchor a = BipodAnchor.get(p);
            return a == null ? Double.NaN : a.pivot().y;
        });
        modBus.addListener(RegisterKeyMappingsEvent.class, StanceInput::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, StanceInput::onTick);
        NeoForge.EVENT_BUS.addListener(StanceInput::onMovementInput);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> StanceInput.reset());
    }
}
