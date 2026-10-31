package com.wf.mineassault.coop.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.coop.CoopBarrel;
import com.wf.mineassault.coop.CoopReload;
import com.wf.mineassault.gun.Guns;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.probe.api.ProbeAction;
import com.wf.wflib.probe.api.ProbeContext;
import com.wf.wflib.probe.api.ProbeNode;
import com.wf.wflib.probe.api.ProbeProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Probe nodes on a gunner's held gun, points from the last third-person draw ({@link #drawn}). {@code coopReload}: belt
 * feed (belt-fed; {@code MAG_SOCKET}) or muzzle (rest): link belt / load round. Quick-change barrel: muzzle: heat,
 * wear, change barrel. Refused => why.
 */
public final class CoopProbe {
    private static final int READY = 0xFF9ACD60;
    private static final int REFUSED = 0xFF8A8A8A;
    private static final double RADIUS = 0.2;
    private static final int BAR_W = 80, WEAR = 0xFF7FA0C0;
    private static final Map<Entity, Drawn> DRAWN = new WeakHashMap<>();

    private record Drawn(@Nullable Vec3 muzzle, @Nullable Vec3 feed, long tick) {
    }

    private CoopProbe() {
    }

    public static void register() {
        ProbeProviders.addEntityNodes(MineAssault.id("coop_reload"), e -> e instanceof Player p && p.getMainHandItem().getItem() instanceof GunItem g
                && (g.def().coopReload() || g.def().barrel().quickChange()), CoopProbe::nodes,
                ProbeProviders.CAPABILITY_PRIORITY);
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
        if (def.barrel().quickChange() && d.muzzle != null) {
            barrel(out, ctx, (Player) entity, def, d.muzzle);
        }
        Vec3 at = def.feed() instanceof GunDef.Feed.Belt && d.feed != null ? d.feed : d.muzzle;
        if (at == null || !def.coopReload()) {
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

    private static void barrel(List<ProbeNode> out, ProbeContext ctx, Player gunner, GunDef def, Vec3 at) {
        String[] why = new String[1];
        CoopBarrel.Plan plan = CoopBarrel.plan(ctx.player(), gunner, why);
        BarrelState b = Guns.state(gunner.getMainHandItem()).barrel().at(def.barrel(), ctx.level().getGameTime());
        out.add(new ProbeNode("barrel", at, info -> {
            info.title(gunner.getMainHandItem().getHoverName());
            info.bar((b.temp() - BarrelState.AMBIENT) / (def.barrel().max() - BarrelState.AMBIENT), BAR_W, heat(b),
                    Component.translatable("tooltip.wflib.barrel.temp", Math.round(b.temp())));
            info.bar(1 - b.wear(), BAR_W, WEAR, Component.translatable("tooltip.wflib.barrel.wear",
                    Math.round(b.wear() * 100)));
            ProbeAction a = ProbeAction.of(CoopBarrel.ACTION, Component.translatable("probe.mineassault.coop.barrel"));
            info.action(plan == null ? a.unavailable(CoopReload.reason(why[0])) : a.timed(plan.ticks()));
        }).colour(plan == null ? REFUSED : READY).radius(RADIUS));
    }

    /** Grey cold -> amber hazy -> red glowing. */
    static int heat(BarrelState b) {
        return b.glow() > 0 ? 0xFFE0402A : b.haze() > 0 ? 0xFFE0A030 : 0xFFA0A0A0;
    }
}
