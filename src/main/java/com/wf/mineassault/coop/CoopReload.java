package com.wf.mineassault.coop;

import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.PlayerRounds;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Gates;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.MagRef;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.PackMagazineItem;
import com.wf.mineassault.gun.GunActionResult;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.probe.api.ProbeActions;
import com.wf.wflib.probe.api.ProbeJobs;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Co-op reload: an assistant links a belt into, or loads a round into, a gunner's {@code coopReload} gun through a
 * WFLib timed probe action. {@link #plan} runs on both sides (probe row, server start, per-tick hold, finish).
 */
public final class CoopReload {
    public static final ResourceLocation ACTION = MineAssault.id("coop_reload");
    /** Launcher round, no clip to time it by. */
    static final float LOAD_S = 1.5F;

    /** Gunner -> belt link on them; ends without {@link #apply} => the gunner's own clip cancelled. */
    private static final Map<UUID, Link> LINKS = new HashMap<>();

    private CoopReload() {
    }

    private record Link(ServerPlayer assistant, ServerPlayer gunner, int until) {
    }

    public enum Kind {LINK, LOAD}

    /** {@code slot}: assistant inventory slot of the belt; {@code round}: LOAD's round. */
    public record Plan(Kind kind, int ticks, int slot, @Nullable ResourceLocation round) {
    }

    /** Null => nothing to do; {@code why} gets the reason key when given. */
    @Nullable
    public static Plan plan(Player assistant, Entity target, @Nullable String[] why) {
        if (!(target instanceof Player gunner) || gunner == assistant || !gunner.isAlive()
                || !(gunner.getMainHandItem().getItem() instanceof GunItem g) || !g.def().coopReload()) {
            return refuse(why, "no_gunner");
        }
        if (handsBusy(assistant)) {
            return refuse(why, "hands");
        }
        if (gunner instanceof ServerPlayer sp && Gates.refusal(sp, Gates.Activity.COOP) != null) {
            return refuse(why, "busy");
        }
        GunDef def = g.def();
        GunState s = Guns.state(gunner.getMainHandItem());
        Inventory inv = assistant.getInventory();
        if (def.feed() instanceof GunDef.Feed.Internal) {
            if (GunLogic.internalFree(def, s) == 0) {
                return refuse(why, "full");
            }
            ResourceLocation round = new PlayerRounds(inv.player).first(d -> GunLogic.acceptsRound(def, d));
            return round == null ? refuse(why, "no_ammo")
                    : new Plan(Kind.LOAD, Math.round(LOAD_S * 20), -1, round);
        }
        if (!(def.feed() instanceof GunDef.Feed.Belt)) {
            return refuse(why, "no_gunner");
        }
        boolean any = false;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof PackMagazineItem m) || !GunLogic.acceptsMagazine(def, m.def())
                    || MagFill.contents(st).isEmpty()) {
                continue;
            }
            any = true;
            if (linkable(s, st, m.def())) {
                return new Plan(Kind.LINK, ActionTimes.ticks(def, GunAction.BELT_LINK), i, null);
            }
        }
        return refuse(why, any ? "full" : "no_ammo");
    }

    /** Client: {@link Gates#blocked} only; the rest of the gate is server state. */
    static boolean handsBusy(Player assistant) {
        return assistant instanceof ServerPlayer sp ? Gates.refusal(sp, Gates.Activity.ACTION) != null
                : Gates.blocked(assistant);
    }

    /** Empty gun seats it; else same belt item, links within {@code maxLinks}. */
    private static boolean linkable(GunState s, ItemStack belt, MagazineDef def) {
        if (s.mag().isEmpty()) {
            return true;
        }
        MagRef seated = s.mag().get();
        return seated.item().value() == belt.getItem()
                && seated.contents().canLink(MagFill.contents(belt), def.capacity(), def.maxLinks());
    }

    @Nullable
    private static Plan refuse(@Nullable String[] why, String key) {
        if (why != null) {
            why[0] = key;
        }
        return null;
    }

    public static Component reason(String key) {
        return Component.translatable("probe.mineassault.coop." + key);
    }

    /** Applies {@code p} to the gunner's gun; false when the plan no longer matches (inventory changed). */
    static boolean apply(Player assistant, Player gunner, Plan p) {
        ItemStack gun = gunner.getMainHandItem();
        GunDef def = ((GunItem) gun.getItem()).def();
        GunState s = Guns.state(gun);
        Inventory inv = assistant.getInventory();
        if (p.kind == Kind.LOAD) {
            if (new PlayerRounds(inv.player).take(p.round, 1) != 1) {
                return false;
            }
            Guns.set(gun, GunLogic.chamberIfEmpty(def, GunLogic.loadInternal(def, s, p.round, 1)));
            return true;
        }
        ItemStack belt = inv.items.get(p.slot);
        MagRef in = Guns.magRef(belt);
        MagazineDef md = in.def();
        MagRef seated = s.mag().map(m -> m.with(m.contents().link(in.contents(), md.capacity(), md.maxLinks())))
                .orElse(in);
        Guns.set(gun, GunLogic.chamberIfEmpty(def, s.withMag(Optional.of(seated))));
        inv.items.set(p.slot, ItemStack.EMPTY);
        inv.setChanged();
        return true;
    }

    public static void register() {
        ProbeActions.registerTimedEntity(ACTION, new ProbeActions.TimedEntity() {
            @Override
            public int ticks(ServerPlayer player, Entity entity, int arg) {
                String[] why = new String[1];
                Plan p = plan(player, entity, why);
                if (p == null) {
                    player.displayClientMessage(reason(why[0]), true);
                    return 0;
                }
                if (p.kind == Kind.LINK && entity instanceof ServerPlayer gunner) {
                    ServerGunFx.coopLink(gunner);
                    LINKS.put(gunner.getUUID(), new Link(player, gunner, player.server.getTickCount() + p.ticks + 1));
                }
                return Math.max(p.ticks, 1);
            }

            @Override
            public boolean holds(ServerPlayer player, Entity entity, int arg) {
                return plan(player, entity, null) != null;
            }

            @Override
            public boolean perform(ServerPlayer player, Entity entity, int arg) {
                Plan p = plan(player, entity, null);
                boolean ok = p != null && apply(player, (Player) entity, p);
                Link l = LINKS.remove(entity.getUUID());
                if (!ok && l != null) {
                    cancelClip(l.gunner);
                }
                return ok;
            }
        });
    }

    /** Link job gone (cancelled, or overran) without finishing. */
    public static void onServerTick(ServerTickEvent.Post e) {
        if (LINKS.isEmpty()) {
            return;
        }
        int now = e.getServer().getTickCount();
        LINKS.values().removeIf(l -> {
            boolean over = !ProbeJobs.busy(l.assistant) || now > l.until;
            if (over) {
                cancelClip(l.gunner);
            }
            return over;
        });
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        LINKS.clear();
    }

    private static void cancelClip(ServerPlayer gunner) {
        if (!gunner.hasDisconnected()) {
            PacketDistributor.sendToPlayer(gunner, new GunActionResult(GunActions.Kind.RELOAD,
                    GunActions.Result.CANCELLED));
        }
    }

    /** Gunner hit => the assistant's job on them stops. */
    public static void onDamage(LivingDamageEvent.Post e) {
        if (e.getEntity() instanceof ServerPlayer p && p.getMainHandItem().getItem() instanceof GunItem) {
            if (!p.server.isSameThread()) {
                p.server.execute(() -> ProbeJobs.cancelOn(p, ProbeJobs.Reason.TARGET_HURT));
                return;
            }
            ProbeJobs.cancelOn(p, ProbeJobs.Reason.TARGET_HURT);
        }
    }
}
