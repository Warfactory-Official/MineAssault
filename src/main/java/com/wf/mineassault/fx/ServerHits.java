package com.wf.mineassault.fx;

import com.norwood.ahf.part.HitboxPart;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.HitConfirm;
import com.wf.wflib.round.RoundDamageSource;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.IdentityHashMap;
import java.util.Map;

/** Round damage by a gun-holding player -> one {@link HitConfirm} per shooter per tick (pellets fold). Server thread. */
public final class ServerHits {
    private static final Map<ServerPlayer, HitConfirm.Kind> TICK = new IdentityHashMap<>();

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
        TICK.forEach((p, k) -> PacketDistributor.sendToPlayer(p, new HitConfirm(k)));
        TICK.clear();
    }
}
