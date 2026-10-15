package com.wf.mineassault.client;

import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.probe.ProbeAction;
import com.wf.wflib.probe.ProbeContext;
import com.wf.wflib.probe.ProbeNode;
import com.wf.wflib.probe.ProbeRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Probe node on a gunner's held {@code coopReload} gun: belt feed (belt-fed; {@code MAG_SOCKET}) or muzzle (rest):
 * link belt / load round, or why not. Points from the last third-person draw ({@link #drawn}).
 */
public final class CoopProbe {
    private static final int READY = 0xFF9ACD60;
    private static final int REFUSED = 0xFF8A8A8A;
    private static final double RADIUS = 0.2;
    private static final Map<Entity, Drawn> DRAWN = new WeakHashMap<>();

    private record Drawn(@Nullable Vec3 muzzle, @Nullable Vec3 feed, long tick) {
    }

    private CoopProbe() {
    }

    static void register() {
        ProbeRegistry.addEntityNodes(e -> e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem g
                && g.def().coopReload(), CoopProbe::nodes, ProbeRegistry.CAPABILITY_PRIORITY);
    }

    /** Third-person gun draw of {@code entity}: world muzzle / feed points. */
    public static void drawn(Entity entity, @Nullable Vec3 muzzle, @Nullable Vec3 feed) {
        DRAWN.put(entity, new Drawn(muzzle, feed, entity.level().getGameTime()));
    }

    private static void nodes(List<ProbeNode> out, ProbeContext ctx, Entity entity) {
        Drawn d = DRAWN.get(entity);
        if (entity == ctx.player() || d == null || ctx.level().getGameTime() - d.tick > 2) {
            return;
        }
        GunDef def = ((GunItem) ((Player) entity).getMainHandItem().getItem()).def();
        Vec3 at = def.feed() instanceof GunDef.Feed.Belt && d.feed != null ? d.feed : d.muzzle;
        if (at == null) {
            return;
        }
        String[] why = new String[1];
        CoopReload.Plan plan = CoopReload.plan(ctx.player(), entity, why);
        out.add(new ProbeNode("coop", at, info -> {
            info.title(((Player) entity).getMainHandItem().getHoverName());
            if (plan == null) {
                info.action(ProbeAction.of(CoopReload.ACTION, Component.translatable("probe.mineassault.coop.action"))
                        .unavailable(CoopReload.reason(why[0])));
                return;
            }
            String key = plan.kind() == CoopReload.Kind.LINK ? "link" : "load";
            info.action(ProbeAction.of(CoopReload.ACTION, Component.translatable("probe.mineassault.coop." + key))
                    .timed(plan.ticks()));
        }).colour(plan == null ? REFUSED : READY).radius(RADIUS));
    }
}
