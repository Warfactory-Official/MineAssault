package com.wf.mineassault.grenade.client;

import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.grenade.GrenadePayloads;
import com.wf.mineassault.grenade.GrenadePoses;
import com.wf.wflib.platform.world.Levels;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Map;
import java.util.WeakHashMap;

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

    /** Game time of other players' pulls, until the grenade leaves the hand. */
    private static final Map<Player, Long> PULLED = new WeakHashMap<>();

    /** Game time at which another player pulled the grenade in hand; -1 = none pulled, or the local player. */
    public static long pulledAt(Player p) {
        return PULLED.getOrDefault(p, -1L);
    }

    /** Another player's {@link GrenadePayloads.Body}, at its stamp. */
    public static void onBody(GrenadePayloads.Body b) {
        GunFx.at(b.stamp(), () -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null && level.getEntity(b.entity()) instanceof Player p) {
                GrenadePoses.apply(p, b.move(), b.cocked());
                if (b.move() == GrenadePoses.Move.PIN) {
                    PULLED.put(p, Levels.time(level));
                } else {
                    PULLED.remove(p);
                }
            }
        });
    }
}
