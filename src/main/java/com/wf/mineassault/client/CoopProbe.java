package com.wf.mineassault.client;

import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.item.GunItem;
import com.wf.wflib.probe.ProbeAction;
import com.wf.wflib.probe.ProbeContext;
import com.wf.wflib.probe.ProbeInfo;
import com.wf.wflib.probe.ProbeRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Probe row on a gunner holding a {@code coopReload} gun: link belt / load round, or why not. */
final class CoopProbe {
    private CoopProbe() {
    }

    static void register() {
        ProbeRegistry.addEntities(e -> e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem g
                && g.def().coopReload(), CoopProbe::append, ProbeRegistry.CAPABILITY_PRIORITY);
    }

    private static void append(ProbeInfo info, ProbeContext ctx, Entity entity) {
        if (entity == ctx.player()) {
            return;
        }
        String[] why = new String[1];
        CoopReload.Plan plan = CoopReload.plan(ctx.player(), entity, why);
        if (plan == null) {
            info.action(ProbeAction.of(CoopReload.ACTION, Component.translatable("probe.mineassault.coop.action"))
                    .unavailable(CoopReload.reason(why[0])));
            return;
        }
        String key = plan.kind() == CoopReload.Kind.LINK ? "link" : "load";
        info.action(ProbeAction.of(CoopReload.ACTION, Component.translatable("probe.mineassault.coop." + key))
                .timed(plan.ticks()));
    }
}
