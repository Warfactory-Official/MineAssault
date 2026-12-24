package com.wf.mineassault.coop;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.gun.*;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.probe.api.ProbeActions;
import com.wf.wflib.probe.api.ProbeJobs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Co-op barrel change: an assistant swaps a gunner's quick-change barrel for the coolest matching spare in the
 * assistant's inventory ({@code barrel.swap.coop}); the gunner cannot fire or act meanwhile. {@link #plan}: both sides.
 */
public final class CoopBarrel {
    public static final ResourceLocation ACTION = MineAssault.id("coop_barrel");

    /** Gunner -> running change. */
    private static final Map<UUID, Change> CHANGES = new HashMap<>();

    private static final class Change {
        final ServerPlayer assistant, gunner;
        /** Server ticks. */
        final int commitAt, until;
        boolean applied;

        Change(ServerPlayer assistant, ServerPlayer gunner, int commitAt, int until) {
            this.assistant = assistant;
            this.gunner = gunner;
            this.commitAt = commitAt;
            this.until = until;
        }
    }

    public record Plan(int ticks) {
    }

    private CoopBarrel() {
    }

    /** Server: an assistant is changing {@code gunner}'s barrel. */
    public static boolean changing(Player gunner) {
        return CHANGES.containsKey(gunner.getUUID());
    }

    /** Null => nothing to do; {@code why} gets the reason key when given. */
    @Nullable
    public static Plan plan(Player assistant, Entity target, @Nullable String[] why) {
        if (!(target instanceof Player gunner) || gunner == assistant || !gunner.isAlive()
                || !(gunner.getMainHandItem().getItem() instanceof GunItem g) || !g.def().barrel().quickChange()) {
            return refuse(why, "no_gunner");
        }
        if (CoopReload.handsBusy(assistant)) {
            return refuse(why, "hands");
        }
        Change c = CHANGES.get(gunner.getUUID());
        if (gunner instanceof ServerPlayer sp && Gates.refusal(sp, Gates.Activity.COOP) != null
                || c != null && c.assistant != assistant) {
            return refuse(why, "busy");
        }
        GunDef def = g.def();
        return GunActions.spare(assistant, def) == null ? refuse(why, "no_barrel")
                : new Plan(def.barrel().swap().coopTicks());
    }

    @Nullable
    private static Plan refuse(@Nullable String[] why, String key) {
        if (why != null) {
            why[0] = key;
        }
        return null;
    }

    static boolean apply(Player assistant, Player gunner) {
        ItemStack gun = gunner.getMainHandItem();
        GunDef def = ((GunItem) gun.getItem()).def();
        ItemStack spare = GunActions.spare(assistant, def);
        if (spare == null) {
            return false;
        }
        long now = gunner.level().getGameTime();
        GunState s = Guns.state(gun);
        Guns.set(gun, s.withBarrel(Barrels.exchange(spare, Optional.empty(), s.barrel().at(def.barrel(), now), now).state()));
        assistant.getInventory().setChanged();
        return true;
    }

    public static void register() {
        ProbeActions.registerTimedEntity(ACTION, new ProbeActions.TimedEntity() {
            @Override
            public int ticks(ServerPlayer player, Entity entity, int arg) {
                String[] why = new String[1];
                Plan p = plan(player, entity, why);
                if (p == null) {
                    player.displayClientMessage(CoopReload.reason(why[0]), true);
                    return 0;
                }
                ServerPlayer gunner = (ServerPlayer) entity;
                ServerGunFx.coopBarrel(gunner);
                int now = player.server.getTickCount();
                Float commit = ((GunItem) gunner.getMainHandItem().getItem()).def().commits().get(GunAction.BARREL_ASSIST);
                CHANGES.put(gunner.getUUID(), new Change(player, gunner,
                        now + (commit == null ? p.ticks : Math.round(commit * 20)), now + p.ticks + 1));
                hands(player, gunner, p.ticks);
                return p.ticks;
            }

            @Override
            public boolean holds(ServerPlayer player, Entity entity, int arg) {
                return plan(player, entity, null) != null;
            }

            @Override
            public boolean perform(ServerPlayer player, Entity entity, int arg) {
                Change c = CHANGES.remove(entity.getUUID());
                boolean ok = c != null && c.applied
                        || plan(player, entity, null) != null && apply(player, (Player) entity);
                if (!ok && c != null) {
                    cancelClip(c.gunner);
                }
                return ok;
            }
        });
    }

    /** Commit due => barrels exchanged; job gone (cancelled, or overran) without finishing => clip cancelled. */
    public static void onServerTick(ServerTickEvent.Post e) {
        if (CHANGES.isEmpty()) {
            return;
        }
        int now = e.getServer().getTickCount();
        CHANGES.values().removeIf(c -> {
            boolean over = !ProbeJobs.busy(c.assistant) || now > c.until;
            if (over) {
                hands(c.assistant, c.gunner, 0);
                cancelClip(c.gunner);
            } else if (!c.applied && now >= c.commitAt && plan(c.assistant, c.gunner, null) != null) {
                c.applied = apply(c.assistant, c.gunner);
            }
            return over;
        });
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        CHANGES.clear();
    }

    private static void hands(ServerPlayer assistant, ServerPlayer gunner, int ticks) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(assistant,
                new CoopHands(assistant.getId(), gunner.getId(), ticks));
    }

    private static void cancelClip(ServerPlayer gunner) {
        if (!gunner.hasDisconnected()) {
            PacketDistributor.sendToPlayer(gunner, new GunActionResult(GunActions.Kind.BARREL,
                    GunActions.Result.CANCELLED));
        }
    }
}
