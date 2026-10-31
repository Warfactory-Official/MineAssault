package com.wf.mineassault.grenade.client;

import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.grenade.GrenadePoses;
import com.wf.mineassault.grenade.GrenadePayloads;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;

/** Client half of {@code grenade}. */
public final class GrenadeClient {
    private GrenadeClient() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(EventPriority.LOW, EndClientResourceReloadEvent.class, e -> GrenadeViewmodel.onReload());
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onInteract);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onScroll);
        NeoForge.EVENT_BUS.addListener(LocalGrenade::onTickPre);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, LocalGrenade::onTick);
        NeoForge.EVENT_BUS.addListener(GrenadeViewmodel::onRenderHand);
    }

    /** Another player's {@link GrenadePayloads.Body}, at its stamp. */
    public static void onBody(GrenadePayloads.Body b) {
        GunFx.at(b.stamp(), () -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null && level.getEntity(b.entity()) instanceof Player p) {
                GrenadePoses.apply(p, b.move(), b.cocked());
            }
        });
    }
}
