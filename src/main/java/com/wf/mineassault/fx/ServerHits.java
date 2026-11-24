package com.wf.mineassault.fx;

import com.norwood.ahf.part.HitboxPart;
import com.wf.mineassault.gun.GunItem;
import com.wf.wflib.round.api.RoundDamageSource;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Round damage by a gun-holding player -> one {@link HitConfirm} per shooter per tick (pellets fold). Merge any thread, drain server thread. */
public final class ServerHits {
    private static final Map<ServerPlayer, HitConfirm.Kind> TICK = new ConcurrentHashMap<>();

    private ServerHits() {
    }

    public static void onDamage(LivingDamageEvent.Post e) {
        if (!(e.getSource() instanceof RoundDamageSource rs) || !(rs.shooter() instanceof ServerPlayer p)
                || p == e.getEntity() || !(p.getMainHandItem().getItem() instanceof GunItem)) {
            return;
        }
        HitConfirm.Kind k = e.getEntity().isDeadOrDying() ? HitConfirm.Kind.KILL
                : rs.hitPart() == HitboxPart.HEAD ? HitConfirm.Kind.HEAD : HitConfirm.Kind.HIT;
        TICK.merge(p, k, (a, b) -> a.ordinal() >= b.ordinal() ? a : b);
    }

    public static void onServerTick(ServerTickEvent.Post e) {
        for (var it = TICK.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            it.remove();
            PacketDistributor.sendToPlayer(en.getKey(), new HitConfirm(en.getValue()));
        }
    }
}
