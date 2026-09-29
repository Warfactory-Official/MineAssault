package com.wf.mineassault.gun;

import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * Timed gun actions on the held gun, server thread only. Effect applies when the timer ends; switching slot or item,
 * death, removal => cancelled, nothing applied.
 */
public final class GunActions {
    public enum Kind {RELOAD, UNLOAD, CYCLE, MODE}

    /** {@code CANCELLED}: co-op step on the holder's gun ended unfinished. */
    public enum Result {STARTED, DONE, BUSY, NO_GUN, REFUSED, CANCELLED}

    private enum Phase {MAIN, LOAD_START, LOAD_LOOP, LOAD_END}

    private static final class Running {
        final Kind kind;
        final int slot;
        final Item gun;
        Phase phase;
        int left;
        /** RELOAD, magazine feed: inventory slot + stack at start. */
        int magSlot = -1;
        ItemStack magSnapshot = ItemStack.EMPTY;
        /** RELOAD, coupled magazine: flip to the next half. */
        boolean quick;
        /** RELOAD, internal feed. */
        boolean perRound;
        @Nullable
        ResourceLocation round;

        Running(Kind kind, int slot, Item gun, Phase phase, int left) {
            this.kind = kind;
            this.slot = slot;
            this.gun = gun;
            this.phase = phase;
            this.left = left;
        }
    }

    private static final Map<ServerPlayer, Running> RUNNING = new IdentityHashMap<>();
    /** reloadQuick clip chain: MW falls back to the full reload phases. */
    public static final GunAction[] QUICK = {GunAction.RELOAD_QUICK, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL};

    private GunActions() {
    }

    public static boolean busy(ServerPlayer p) {
        return RUNNING.containsKey(p);
    }

    public static void cancel(ServerPlayer p) {
        RUNNING.remove(p);
    }

    /** {@code magSlot}: RELOAD candidate inventory slot; {@code < 0} => fullest differing accepted magazine. */
    public static Result start(ServerPlayer p, Kind kind, int magSlot) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g)) {
            return Result.NO_GUN;
        }
        if (RUNNING.containsKey(p)) {
            return Result.BUSY;
        }
        if (Gates.blocked(p)) {
            return Result.REFUSED;
        }
        GunDef def = g.def();
        GunState s = Guns.state(held);
        if (def.disposable() != null && (kind == Kind.RELOAD || kind == Kind.UNLOAD)) {
            return Result.REFUSED;
        }
        Running r = switch (kind) {
            case MODE -> def.fireModes().size() < 2 ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.MODE_SWITCH));
            case CYCLE -> def.action() != GunDef.Action.MANUAL ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.CYCLE));
            case UNLOAD -> (GunLogic.internalFeed(def) ? s.internal().isEmpty() : s.mag().isEmpty()) ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.UNLOAD));
            case RELOAD -> GunLogic.internalFeed(def) ? startLoad(p, g, def, s) : startSwap(p, g, def, s, magSlot);
        };
        if (r == null) {
            return Result.REFUSED;
        }
        ServerGunFx.action(p, headline(def, s, r));
        if (advance(p, r)) {
            return Result.DONE;
        }
        RUNNING.put(p, r);
        return Result.STARTED;
    }

    /** First step the client animates for {@code r} (LocalGun's choice). */
    private static GunAction headline(GunDef def, GunState s, Running r) {
        return switch (r.kind) {
            case MODE -> GunAction.MODE_SWITCH;
            case CYCLE -> GunAction.CYCLE;
            case UNLOAD -> GunAction.UNLOAD;
            case RELOAD -> r.phase != Phase.MAIN ? GunAction.LOAD_START
                    : r.quick ? GunAction.RELOAD_QUICK
                    : s.mag().isEmpty() && ActionTimes.has(def, GunAction.LOAD_START) ? GunAction.LOAD_START
                    : s.mag().isPresent() && GunLogic.tactical(def, s) ? GunAction.RELOAD_TACTICAL
                    : GunAction.RELOAD_EMPTY;
        };
    }

    private static Running main(Kind kind, ServerPlayer p, GunItem g, int ticks) {
        return new Running(kind, p.getInventory().selected, g, Phase.MAIN, ticks);
    }

    @Nullable
    private static Running startSwap(ServerPlayer p, GunItem g, GunDef def, GunState s, int magSlot) {
        if (GunLogic.quick(def, s)) {
            Running r = main(Kind.RELOAD, p, g, ActionTimes.ticks(def, QUICK));
            r.quick = true;
            return r;
        }
        Inventory inv = p.getInventory();
        int slot = magSlot >= 0 ? (magSlot < inv.items.size() && fits(def, s, inv.items.get(magSlot)) ? magSlot : -1)
                : bestMagazine(inv, def, s);
        if (slot < 0) {
            return null;
        }
        int ticks;
        if (s.mag().isEmpty()) {
            ticks = ActionTimes.has(def, GunAction.LOAD_START)
                    ? ActionTimes.ticks(def, GunAction.LOAD_START) + loadTicks(def, GunAction.LOAD_END)
                    : ActionTimes.ticks(def, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL);
        } else {
            ticks = GunLogic.tactical(def, s) ? ActionTimes.ticks(def, GunAction.RELOAD_TACTICAL)
                    : ActionTimes.ticks(def, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL);
        }
        Running r = main(Kind.RELOAD, p, g, ticks);
        r.magSlot = slot;
        r.magSnapshot = inv.items.get(slot).copy();
        return r;
    }

    private static boolean fits(GunDef def, GunState s, ItemStack st) {
        return Guns.isMagazine(st) && GunLogic.canSwapTo(def, s, Guns.magRef(st));
    }

    /** Most rounds, lowest slot on ties; -1 none. */
    public static int bestMagazine(Inventory inv, GunDef def, GunState s) {
        int best = -1;
        int bestN = 0;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (fits(def, s, st) && Guns.contents(st).total() > bestN) {
                best = i;
                bestN = Guns.contents(st).total();
            }
        }
        return best;
    }

    @Nullable
    private static Running startLoad(ServerPlayer p, GunItem g, GunDef def, GunState s) {
        ResourceLocation round = nextRound(p.getInventory(), def, null);
        if (round == null || GunLogic.internalFree(def, s) == 0) {
            return null;
        }
        Running r = new Running(Kind.RELOAD, p.getInventory().selected, g, Phase.LOAD_START,
                loadTicks(def, GunAction.LOAD_START));
        r.perRound = ((GunDef.Feed.Internal) def.feed()).perRound()
                && (ActionTimes.has(def, GunAction.LOAD_LOOP) || !ActionTimes.has(def, GunAction.LOAD_START));
        r.round = round;
        return r;
    }

    /** Authored loadStart => other load phases absent = 0 s; nothing authored => fallback. */
    private static int loadTicks(GunDef def, GunAction a) {
        return ActionTimes.has(def, a) || !ActionTimes.has(def, GunAction.LOAD_START) ? ActionTimes.ticks(def, a) : 0;
    }

    /** Keeps {@code prefer} while the inventory has it. */
    @Nullable
    private static ResourceLocation nextRound(Inventory inv, GunDef def, @Nullable ResourceLocation prefer) {
        if (prefer != null && Inv.count(inv, prefer) > 0) {
            return prefer;
        }
        return Inv.firstRound(inv, d -> GunLogic.acceptsRound(def, d));
    }

    public static void onServerTick(ServerTickEvent.Post e) {
        if (RUNNING.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<ServerPlayer, Running>> it = RUNNING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ServerPlayer, Running> en = it.next();
            ServerPlayer p = en.getKey();
            Running r = en.getValue();
            if (p.isRemoved() || !p.isAlive() || p.getInventory().selected != r.slot
                    || p.getMainHandItem().getItem() != r.gun || --r.left <= 0 && advance(p, r)) {
                it.remove();
            }
        }
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        RUNNING.clear();
    }

    /** Applies every phase whose timer ran out; true => action over. */
    private static boolean advance(ServerPlayer p, Running r) {
        while (r.left <= 0) {
            ItemStack gun = p.getMainHandItem();
            GunDef def = ((GunItem) gun.getItem()).def();
            GunState s = Guns.state(gun);
            switch (r.kind) {
                case MODE -> {
                    Guns.set(gun, GunLogic.nextMode(def, s));
                    return true;
                }
                case CYCLE -> {
                    GunLogic.Cycled c = GunLogic.cycle(def, s);
                    Guns.set(gun, c.after());
                    if (c.ejected() != null) {
                        Inv.giveRounds(p, c.ejected(), 1);
                    }
                    return true;
                }
                case UNLOAD -> {
                    if (GunLogic.internalFeed(def)) {
                        Guns.set(gun, s.withInternal(MagContents.EMPTY));
                        Inv.giveRuns(p, s.internal().runs());
                    } else {
                        GunLogic.Swapped u = GunLogic.unloadMag(s);
                        Guns.set(gun, u.after());
                        Magazines.ejected(u.ejected().orElse(null)).forEach(st -> Inv.give(p, st));
                    }
                    return true;
                }
                case RELOAD -> {
                    if (r.quick) {
                        if (GunLogic.quick(def, s)) {
                            Guns.set(gun, GunLogic.flip(def, s));
                        }
                        return true;
                    }
                    if (r.phase == Phase.MAIN) {
                        finishSwap(p, r, gun, def, s);
                        return true;
                    }
                    if (loadPhase(p, r, gun, def, s)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void finishSwap(ServerPlayer p, Running r, ItemStack gun, GunDef def, GunState s) {
        Inventory inv = p.getInventory();
        ItemStack cand = inv.items.get(r.magSlot);
        if (!ItemStack.matches(cand, r.magSnapshot) || !fits(def, s, cand)) {
            return;
        }
        GunLogic.Swapped sw = GunLogic.swap(def, s, Guns.magRef(cand));
        Guns.set(gun, sw.after());
        inv.items.set(r.magSlot, ItemStack.EMPTY);
        var out = Magazines.ejected(sw.ejected().orElse(null));
        for (int i = 0; i < out.size(); i++) {
            if (i == 0) {
                inv.items.set(r.magSlot, out.getFirst());
            } else {
                Inv.give(p, out.get(i));
            }
        }
        inv.setChanged();
    }

    /** Internal feed: loadStart -> loadLoop per round -> loadEnd -> chamber. True => done. */
    private static boolean loadPhase(ServerPlayer p, Running r, ItemStack gun, GunDef def, GunState s) {
        Inventory inv = p.getInventory();
        switch (r.phase) {
            case LOAD_START -> {
                if (r.perRound) {
                    r.phase = Phase.LOAD_LOOP;
                    r.left = loadTicks(def, GunAction.LOAD_LOOP);
                    ServerGunFx.action(p, GunAction.LOAD_LOOP);
                    return false;
                }
                while (GunLogic.internalFree(def, s) > 0 && (r.round = nextRound(inv, def, r.round)) != null) {
                    int n = Inv.take(inv, r.round, GunLogic.internalFree(def, s));
                    s = GunLogic.loadInternal(def, s, r.round, n);
                }
                Guns.set(gun, s);
                toEnd(r, def);
                ServerGunFx.action(p, GunAction.LOAD_END);
                return false;
            }
            case LOAD_LOOP -> {
                r.round = nextRound(inv, def, r.round);
                if (r.round != null && GunLogic.internalFree(def, s) > 0) {
                    Inv.take(inv, r.round, 1);
                    s = GunLogic.loadInternal(def, s, r.round, 1);
                    Guns.set(gun, s);
                }
                if (GunLogic.internalFree(def, s) > 0 && nextRound(inv, def, r.round) != null) {
                    r.left = loadTicks(def, GunAction.LOAD_LOOP);
                    ServerGunFx.action(p, GunAction.LOAD_LOOP);
                } else {
                    toEnd(r, def);
                    ServerGunFx.action(p, GunAction.LOAD_END);
                }
                return false;
            }
            case LOAD_END -> {
                Guns.set(gun, GunLogic.chamberIfEmpty(def, s));
                return true;
            }
            default -> throw new IllegalStateException(r.phase.name());
        }
    }

    private static void toEnd(Running r, GunDef def) {
        r.phase = Phase.LOAD_END;
        r.left = loadTicks(def, GunAction.LOAD_END);
    }

    public static Optional<Kind> running(ServerPlayer p) {
        return Optional.ofNullable(RUNNING.get(p)).map(r -> r.kind);
    }
}
