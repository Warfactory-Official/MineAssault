package com.wf.mineassault.grenade.client;

import com.wf.mineassault.fx.client.GunFx;
import com.wf.mineassault.grenade.GrenadePayloads;
import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.mineassault.grenade.GrenadeItem;
import com.wf.mineassault.grenade.GrenadePoses;
import com.wf.mineassault.grenade.LiveGrenade;
import dev.engine_room.flywheel.api.event.EndClientResourceReloadEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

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
        WickFx.register(modBus);
        NeoForge.EVENT_BUS.addListener(GrenadeClient::onRenderLevel);
    }

    /** Other players who pulled / struck: entity id -> game time. */
    private static final Map<Integer, Long> STRUCK = new HashMap<>();

    /** The burning wick in another player's hand; the holder's own is in the viewmodel. */
    private static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || STRUCK.isEmpty() || !WickFx.ready()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        STRUCK.entrySet().removeIf(entry -> {
            if (!(mc.level != null && mc.level.getEntity(entry.getKey()) instanceof Player p
                    && p.getMainHandItem().getItem() instanceof GrenadeItem item
                    && LiveGrenade.of(item.def()) instanceof LiveGrenade live && live.lit(p.getMainHandItem()))) {
                return true;
            }
            if (mc.level.getGameTime() - entry.getValue() >= GrenadeHandling.LIGHT_TICKS) {
                Vec3 look = p.getViewVector(pt);
                Vec3 at = p.getEyePosition(pt).add(look.scale(0.35)).add(look.cross(new Vec3(0, 1, 0)).normalize()
                        .scale(0.35)).add(0, -0.3, 0).subtract(e.getCamera().getPosition());
                WickFx.burning(buffers, e.getPoseStack().last().pose(), at.toVector3f(),
                        e.getCamera().rotation(), new Vector3f(0, 1, 0), 0.08F, (p.tickCount + pt) / 20F, 0.6F);
            }
            return false;
        });
        WickFx.end(buffers);
    }

    /** Another player's {@link GrenadePayloads.Body}, at its stamp. */
    public static void onBody(GrenadePayloads.Body b) {
        GunFx.at(b.stamp(), () -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null && level.getEntity(b.entity()) instanceof Player p) {
                GrenadePoses.apply(p, b.move(), b.cocked());
                if (b.move() == GrenadePoses.Move.PIN) {
                    STRUCK.put(p.getId(), level.getGameTime());
                } else {
                    STRUCK.remove(p.getId());
                }
            }
        });
    }
}
