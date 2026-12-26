package com.wf.mineassault.gun;

import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.pack.ServerConfig;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.PlayerRounds;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Timed gun actions on the held gun's armed weapon ({@link Underbarrel}), server thread only. Effect applies when the
 * timer ends, or a one-step magazine reload / barrel change at its {@link GunDef#commits} point; switching slot, item or armed weapon,
 * death, removal, weapons blocked => cancelled, nothing applied unless committed.
 */
public final class GunActions {
    public enum Kind {RELOAD, UNLOAD, CYCLE, MODE, UNJAM, BARREL, SERVICE, CLEAN, CHARGE}

    /**
     * {@code CANCELLED}: running action cancelled by weapons blocked, or co-op step on the holder's gun ended
     * unfinished. {@code STOPPING}: per-round load ends early.
     */
    public enum Result {STARTED, DONE, BUSY, NO_GUN, REFUSED, CANCELLED, STOPPING}

    private static final class Running {
        final Kind kind;
        final int slot;
        final Item gun;
        final ActionClock clock;
        /** Armed weapon at start: the underbarrel. */
        boolean under;
        /** RELOAD, magazine feed: inventory slot + stack at start. */
        int magSlot = -1;
        ItemStack magSnapshot = ItemStack.EMPTY;
        /** RELOAD, cell feed: {@link #magSlot} holds the incoming cell. */
        boolean cell;
        /** RELOAD, internal feed. */
        @Nullable
        ResourceLocation round;
        /** Headline; RELOAD: the clock's. */
        GunAction clip;
        boolean manualCharge;
        /** SERVICE: role + spare slot + stack at start. */
        @Nullable
        PartRole role;
        int partSlot = -1;
        ItemStack partSnapshot = ItemStack.EMPTY;

        Running(Kind kind, int slot, Item gun, ActionClock clock) {
            this.kind = kind;
            this.slot = slot;
            this.gun = gun;
            this.clock = clock;
        }
    }

    private static final Map<ServerPlayer, Running> RUNNING = new IdentityHashMap<>();
    /** unjam clip chain: no clip => the bolt-cocking {@code charge}. */
    public static final GunAction[] UNJAM = {GunAction.UNJAM, GunAction.CHARGE};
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
        return start(p, kind, magSlot, null);
    }

    /** {@code round}: internal-feed load takes this kind first while carried. */
    public static Result start(ServerPlayer p, Kind kind, int magSlot, @Nullable ResourceLocation round) {
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g)) {
            return Result.NO_GUN;
        }
        Running running = RUNNING.get(p);
        Underbarrel.Armed armed = Underbarrel.armed(g.def(), Guns.state(held));
        boolean manualCharge = ServerConfig.MANUAL_CHARGE.get();
        ActionAdmission.Plan plan = ActionAdmission.plan(kind, armed, running == null ? null : running.clock.loadPhase(),
                new ActionAdmission.PlayerFacts(p), magSlot);
        if (plan instanceof ActionAdmission.StopLoad && running.clock.requestStop()) {
            return Result.STOPPING;
        }
        Gates.Refusal no = Gates.refusal(p, Gates.Activity.ACTION);
        if (no != null) {
            return switch (no) {
                case INACTIVE -> Result.NO_GUN;
                case BLOCKED -> Result.REFUSED;
                case OWN_ACTION, SWITCHING, OTHERS -> Result.BUSY;
            };
        }
        Inventory inv = p.getInventory();
        GunDef def = armed.def();
        Running r = switch (plan) {
            case null -> null;
            case ActionAdmission.StopLoad x -> null;
            case ActionAdmission.Clip c -> {
                Running run = new Running(c.kind(), inv.selected, g, switch (c.kind()) {
                    case UNLOAD -> ActionClock.unload(def, c.ticks());
                    case BARREL -> ActionClock.barrel(def, c.ticks());
                    default -> ActionClock.main(c.ticks());
                });
                run.clip = c.clip();
                yield run;
            }
            case ActionAdmission.Job j -> {
                Running run = new Running(j.kind(), inv.selected, g, ActionClock.main(j.ticks()));
                run.clip = GunAction.SERVICE;
                run.role = j.role();
                run.partSlot = j.slot();
                run.partSnapshot = inv.items.get(j.slot()).copy();
                yield run;
            }
            case ActionAdmission.Load l -> {
                Running run = new Running(Kind.RELOAD, inv.selected, g, ActionClock.load(def, l.chamber()));
                run.round = nextRound(p, def, round);
                yield run;
            }
            case ActionAdmission.Quick q -> new Running(Kind.RELOAD, inv.selected, g, ActionClock.quick(def));
            case ActionAdmission.Cell c -> {
                Running run = new Running(Kind.RELOAD, inv.selected, g, ActionClock.cell(def, armed.state()));
                run.cell = true;
                run.magSlot = c.slot();
                run.magSnapshot = inv.items.get(c.slot()).copy();
                yield run;
            }
            case ActionAdmission.Swap sw -> {
                GunState s = armed.state();
                Running run = new Running(Kind.RELOAD, inv.selected, g, ActionClock.swap(def, s,
                        sw.incoming().contents().total(), seatedBoxed(s), sw.incoming().def().display().model() != null,
                        manualCharge));
                run.magSlot = sw.slot();
                run.magSnapshot = inv.items.get(sw.slot()).copy();
                yield run;
            }
        };
        if (r == null) {
            return Result.REFUSED;
        }
        r.under = armed.under();
        r.manualCharge = manualCharge;
        ServerGunFx.action(p, headline(r), r.kind == Kind.CHARGE ? armed.state().chamber() : Optional.empty());
        if (advance(p, r)) {
            return Result.DONE;
        }
        RUNNING.put(p, r);
        return Result.STARTED;
    }

    /** First step the client animates for {@code r}. */
    private static GunAction headline(Running r) {
        return r.kind == Kind.RELOAD ? r.clock.headline() : r.clip;
    }

    /** Coolest spare barrel of {@code def}'s quick-change type in {@code p}'s inventory, else null. */
    @Nullable
    public static ItemStack spare(Player p, GunDef def) {
        return def.barrel().type().map(t -> Barrels.coolest(p.getInventory().items, t, p.level().getGameTime()))
                .orElse(null);
    }

    /** Seated magazine has a {@link MagazineDef.Display#model}, i.e. a box to show coming out; none seated => false. */
    public static boolean seatedBoxed(GunState s) {
        return s.mag().map(m -> m.def().display().model() != null).orElse(false);
    }

    /**
     * Magazine-feed reload (not quick) from {@code s} with a magazine of {@code incoming} rounds: played in order,
     * server timer = sum of {@link #stepTicks}. {@code beltFeed} authored + {@code incoming > 0} => after the load /
     * swap. Chamber left empty + {@code charge} authored => {@code charge} last, unless {@code reloadEmpty} is. Open bolt:
     * magazine fed + run dry (bolt forward) => swap + {@code charge}, {@code reloadEmpty} ignored (its source pull
     * is a closed-bolt rifle's: Ultimax left handle pulled on the right).
     * {@code seatedBoxed}/{@code incomingBoxed}: {@link #seatedBoxed} of the currently seated / swap-target
     * magazine, i.e. a box to show coming out / going in. Both false (boxless belt both ends) => no box motion:
     * seated belt {@code beltRemove}d first (if authored), then {@code beltFeed}. A loose belt seated (not boxed, but
     * present) swapped for a box => {@code beltRemove} first, if authored, so the belt is seen leaving before the box
     * goes in.
     * {@link #RELOAD_TACTICAL}/{@link #RELOAD_EMPTY}: box-out only once its matching {@code magInTactical}/
     * {@code magInEmpty} is authored and {@code incomingBoxed}; unsplit family => box-out + box-in in one clip, as
     * before.
     */
    public static List<GunAction> magazineSteps(GunDef def, GunState s, int incoming, boolean seatedBoxed,
                                                 boolean incomingBoxed) {
        return magazineSteps(def, s, incoming, seatedBoxed, incomingBoxed, false);
    }

    public static List<GunAction> magazineSteps(GunDef def, GunState s, int incoming, boolean seatedBoxed,
                                                 boolean incomingBoxed, boolean manualCharge) {
        boolean open = def.action() == GunDef.Action.OPEN;
        boolean emptyClosed = def.action() == GunDef.Action.CLOSED && s.chamber().isEmpty();
        boolean manual = manualCharge && def.action() != GunDef.Action.MANUAL;
        boolean ready = GunLogic.tactical(def, s) || open && GunLogic.powered(def);
        boolean charge = ActionTimes.has(def, GunAction.CHARGE) && (open ? !ready : s.chamber().isEmpty());
        boolean racksInClip = open && def.feed() instanceof GunDef.Feed.Belt;
        boolean feed = incoming > 0 && ActionTimes.has(def, GunAction.BELT_FEED);
        List<GunAction> steps = new ArrayList<>(4);
        if (!seatedBoxed && !incomingBoxed && feed) {
            if (s.mag().isPresent() && ActionTimes.has(def, GunAction.BELT_REMOVE)) {
                steps.add(GunAction.BELT_REMOVE);
            }
        } else if (!seatedBoxed && ActionTimes.has(def, GunAction.LOAD_START)) {
            if (s.mag().isPresent() && ActionTimes.has(def, GunAction.BELT_REMOVE)) {
                steps.add(GunAction.BELT_REMOVE);
            }
            steps.add(GunAction.LOAD_START);
            if (ActionTimes.has(def, GunAction.LOAD_END)) steps.add(GunAction.LOAD_END);
        } else if (seatedBoxed && ready) {
            steps.add(GunAction.RELOAD_TACTICAL);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_TACTICAL)) steps.add(GunAction.MAG_IN_TACTICAL);
            charge = false;
        } else if ((charge && !racksInClip || manual && emptyClosed)
                && (open || manual || !ActionTimes.has(def, GunAction.RELOAD_EMPTY))) {
            steps.add(GunAction.RELOAD_TACTICAL);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_TACTICAL)) steps.add(GunAction.MAG_IN_TACTICAL);
        } else {
            steps.add(GunAction.RELOAD_EMPTY);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_EMPTY)) steps.add(GunAction.MAG_IN_EMPTY);
            charge = false;
        }
        if (feed) {
            steps.add(steps.contains(GunAction.RELOAD_TACTICAL) && ActionTimes.has(def, GunAction.BELT_FEED_OPEN)
                    ? GunAction.BELT_FEED_OPEN : GunAction.BELT_FEED);
        }
        if (charge && !manual) steps.add(GunAction.CHARGE);
        return steps;
    }

    /** One {@link #magazineSteps} step; {@code reloadEmpty} without a clip times as {@code reloadTactical}. */
    public static int stepTicks(GunDef def, GunAction a) {
        return a == GunAction.RELOAD_EMPTY ? ActionTimes.ticks(def, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL)
                : ActionTimes.ticks(def, a);
    }

    /** {@code magSlot >= 0} => that slot if it fits, else -1; {@code < 0} => {@link #bestMagazine}. */
    public static int magazineSlot(Inventory inv, GunDef def, GunState s, int magSlot) {
        return magSlot >= 0 ? (magSlot < inv.items.size() && fits(def, s, inv.items.get(magSlot)) ? magSlot : -1)
                : bestMagazine(inv, def, s);
    }

    public static boolean fits(GunDef def, GunState s, ItemStack st) {
        return Guns.isMagazine(st) && GunLogic.canSwapTo(def, s, Guns.magRef(st));
    }

    /**
     * Accepted cell with the most units, more than the seated one's; lowest slot on ties; -1 none. A stack offers
     * {@link GunDef.Feed.Cell#count} items ({@link #finishCell} seats them); an {@link GunDef.Feed.Cell#inventory} feed takes the whole stack.
     */
    public static int bestCell(Inventory inv, GunDef def, GunState s) {
        GunDef.Feed.Cell feed = (GunDef.Feed.Cell) def.feed();
        int best = -1;
        long bestN = s.cell().isEmpty() ? 0 : Cells.stored(def, s);
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack offered = feed.inventory() ? inv.items.get(i) : seatable(feed, inv.items.get(i));
            if (Cells.accepts(feed, offered) && Cells.stored(feed, offered) > bestN) {
                best = i;
                bestN = Cells.stored(feed, offered);
            }
        }
        return best;
    }

    private static ItemStack seatable(GunDef.Feed.Cell feed, ItemStack s) {
        return s.copyWithCount(Math.min(feed.count(), s.getCount()));
    }

    /**
     * {@link GunDef.Feed.Cell#inventory} gun held, its cell short of a shot (or absent): the best accepted item carried
     * is seated with no action, the spent one goes back in its slot. Server, per player tick.
     */
    public static void topUpInventoryCell(ServerPlayer p) {
        ItemStack gun = p.getMainHandItem();
        if (!(gun.getItem() instanceof GunItem g) || RUNNING.containsKey(p)) {
            return;
        }
        Underbarrel.Armed armed = Underbarrel.armed(g.def(), Guns.state(gun));
        GunDef def = armed.def();
        if (!(def.feed() instanceof GunDef.Feed.Cell c) || !c.inventory()
                || armed.state().cell().isPresent() && GunLogic.roundsLeft(def, armed.state()) > 0) {
            return;
        }
        Inventory inv = p.getInventory();
        int slot = bestCell(inv, def, armed.state());
        if (slot < 0) {
            return;
        }
        ItemStack cand = inv.items.get(slot);
        set(gun, armed, armed.state().withCell(Optional.of(new CellRef(cand))));
        // Inventory cells are consumables (a round stack): a spent one is used up, not handed back.
        inv.items.set(slot, armed.state().cell().map(CellRef::stack).filter(st -> Cells.stored(c, st) > 0)
                .orElse(ItemStack.EMPTY));
        inv.setChanged();
    }

    /** Most rounds, lowest slot on ties; empty only into an empty magwell; -1 none. */
    public static int bestMagazine(Inventory inv, GunDef def, GunState s) {
        int best = -1;
        int bestN = s.mag().isEmpty() ? -1 : 0;
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (fits(def, s, st) && MagFill.contents(st).total() > bestN) {
                best = i;
                bestN = MagFill.contents(st).total();
            }
        }
        return best;
    }

    /** Round an internal-feed load takes: {@code prefer} while carried, else the first accepted. */
    @Nullable
    public static ResourceLocation nextRound(Player p, GunDef def, @Nullable ResourceLocation prefer) {
        AmmoVariant wanted = prefer == null ? null : Ammo.variant(prefer);
        if (wanted != null && GunLogic.acceptsRound(def, wanted) && new PlayerRounds(p).count(prefer) > 0) {
            return prefer;
        }
        return new PlayerRounds(p).first(d -> GunLogic.acceptsRound(def, d));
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
            if (Gates.blocked(p)) {
                it.remove();
                PacketDistributor.sendToPlayer(p, new GunActionResult(r.kind, Result.CANCELLED));
            } else if (p.isRemoved() || !p.isAlive() || p.getInventory().selected != r.slot
                    || p.getMainHandItem().getItem() != r.gun
                    || Underbarrel.selected(Guns.state(p.getMainHandItem())) != null != r.under
                    || r.clock.countdown() && advance(p, r)) {
                it.remove();
            } else {
                if (r.clock.claimDueCommit()) {
                    commit(p, r);
                }
                GunAction step = r.clock.nextStepDue();
                if (step != null) {
                    ServerGunFx.action(p, step);
                }
            }
        }
    }

    public static void onServerStopped(ServerStoppedEvent e) {
        RUNNING.clear();
    }

    /** Applies every phase whose timer ran out; true => action over. */
    private static boolean advance(ServerPlayer p, Running r) {
        while (r.clock.expired()) {
            ItemStack gun = p.getMainHandItem();
            Underbarrel.Armed armed = Underbarrel.armed(((GunItem) gun.getItem()).def(), Guns.state(gun));
            GunDef def = armed.def();
            GunState s = armed.state();
            switch (r.kind) {
                case MODE -> {
                    set(gun, armed, GunLogic.nextMode(def, s));
                    return true;
                }
                case CYCLE -> {
                    GunLogic.Cycled c = GunLogic.cycle(def, s);
                    set(gun, armed, c.after());
                    if (c.ejected() != null) {
                        new PlayerRounds(p).give(c.ejected(), 1);
                    }
                    return true;
                }
                case CHARGE -> {
                    GunLogic.Cycled c = GunLogic.charge(def, s);
                    set(gun, armed, c.after());
                    if (c.ejected() != null) {
                        new PlayerRounds(p).give(c.ejected(), 1);
                    }
                    return true;
                }
                case UNJAM -> {
                    if (s.bolt() == Bolt.JAMMED) {
                        set(gun, armed, GunLogic.clearJam(def, s));
                    }
                    return true;
                }
                case BARREL -> {
                    if (r.clock.claimCommit()) {
                        commit(p, r);
                    }
                    return true;
                }
                case CLEAN -> {
                    ItemStack kit = p.getInventory().items.get(r.partSlot);
                    if (ItemStack.matches(kit, r.partSnapshot) && p.getOffhandItem().isEmpty()) {
                        set(gun, armed, Cleaning.clean(def, s));
                        Cleaning.use(kit);
                        p.getInventory().setChanged();
                        p.displayClientMessage(Component.translatable("mineassault.clean.done"), true);
                    }
                    return true;
                }
                case SERVICE -> {
                    ItemStack spare = p.getInventory().items.get(r.partSlot);
                    if (ItemStack.matches(spare, r.partSnapshot) && p.getOffhandItem().isEmpty()) {
                        float from = PartWear.condition(def.maintenance(), s, r.role);
                        GunState after = Service.exchange(def, s, r.role, spare);
                        set(gun, armed, after);
                        p.getInventory().setChanged();
                        p.displayClientMessage(Component.translatable("mineassault.service.done",
                                Component.translatable("tooltip.mineassault.part." + r.role.key()),
                                Math.round(from * 100),
                                Math.round(PartWear.condition(def.maintenance(), after, r.role) * 100)), true);
                    }
                    return true;
                }
                case UNLOAD -> {
                    if (def.cellFeed()) {
                        s.cell().ifPresent(c -> Cells.returned((GunDef.Feed.Cell) def.feed(), c.stack())
                                .forEach(p.getInventory()::placeItemBackInInventory));
                        set(gun, armed, s.withCell(Optional.empty()));
                    } else if (GunLogic.internalFeed(def)) {
                        set(gun, armed, s.withInternal(MagContents.EMPTY).withSpent(0));
                        new PlayerRounds(p).give(s.internal().runs());
                    } else {
                        GunLogic.Swapped u = GunLogic.unloadMag(s);
                        set(gun, armed, u.after());
                        MagazineActions.ejected(u.ejected().orElse(null)).forEach(st -> p.getInventory().placeItemBackInInventory(st));
                    }
                    return true;
                }
                case RELOAD -> {
                    if (r.clock.main()) {
                        if (r.clock.claimCommit()) {
                            commit(p, r);
                        }
                        return true;
                    }
                    if (loadPhase(p, r, gun, armed)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Armed weapon's {@code after} into the held stack. */
    private static void set(ItemStack gun, Underbarrel.Armed armed, GunState after) {
        Guns.set(gun, armed.put(Guns.state(gun), after));
    }

    /** RELOAD MAIN: the flip / swap, once. Cylinder load / unload: its spent cases left at the eject stroke. */
    private static void commit(ServerPlayer p, Running r) {
        ItemStack gun = p.getMainHandItem();
        Underbarrel.Armed armed = Underbarrel.armed(((GunItem) gun.getItem()).def(), Guns.state(gun));
        if (r.kind == Kind.BARREL) {
            exchangeBarrel(p, gun, armed);
        } else if (r.kind == Kind.UNLOAD || !r.clock.main()) {
            set(gun, armed, armed.state().withSpent(0));
        } else if (r.cell) {
            finishCell(p, r, gun, armed);
        } else if (!r.clock.quickFlip()) {
            finishSwap(p, r, gun, armed);
        } else if (GunLogic.quick(armed.def(), armed.state())) {
            set(gun, armed, GunLogic.flip(armed.def(), armed.state(), autoChamber(armed.def(), r.manualCharge)));
        }
    }

    private static void exchangeBarrel(ServerPlayer p, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        ItemStack spare = spare(p, def);
        if (spare == null) {
            return;
        }
        GunState s = armed.state();
        long now = p.level().getGameTime();
        set(gun, armed, s.withBarrel(Barrels.exchange(spare, Optional.empty(), s.barrel().at(def.barrel(), now), now).state()));
        p.getInventory().setChanged();
    }

    private static void finishSwap(ServerPlayer p, Running r, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        GunState s = armed.state();
        Inventory inv = p.getInventory();
        ItemStack cand = inv.items.get(r.magSlot);
        if (!ItemStack.matches(cand, r.magSnapshot) || !fits(def, s, cand)) {
            return;
        }
        GunLogic.Swapped sw = GunLogic.swap(def, s, Guns.magRef(cand), autoChamber(def, r.manualCharge));
        set(gun, armed, sw.after());
        inv.items.set(r.magSlot, ItemStack.EMPTY);
        var out = MagazineActions.ejected(sw.ejected().orElse(null));
        for (int i = 0; i < out.size(); i++) {
            if (i == 0) {
                inv.items.set(r.magSlot, out.getFirst());
            } else {
                p.getInventory().placeItemBackInInventory(out.get(i));
            }
        }
        inv.setChanged();
    }

    private static void finishCell(ServerPlayer p, Running r, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        GunState s = armed.state();
        Inventory inv = p.getInventory();
        ItemStack cand = inv.items.get(r.magSlot);
        GunDef.Feed.Cell feed = (GunDef.Feed.Cell) def.feed();
        ItemStack in = seatable(feed, cand);
        if (!ItemStack.matches(cand, r.magSnapshot) || !Cells.accepts(feed, in)) {
            return;
        }
        set(gun, armed, s.withCell(Optional.of(new CellRef(in))));
        List<ItemStack> old = new ArrayList<>(s.cell().map(c -> Cells.returned(feed, c.stack())).orElse(List.of()));
        int left = cand.getCount() - in.getCount();
        inv.items.set(r.magSlot, left > 0 ? cand.copyWithCount(left) : old.isEmpty() ? ItemStack.EMPTY : old.removeFirst());
        old.forEach(inv::placeItemBackInInventory);
        inv.setChanged();
    }

    /** Internal feed: loadStart -> loadLoop per round -> loadEnd -> chamber. True => done. */
    private static boolean loadPhase(ServerPlayer p, Running r, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        GunState s = armed.state();
        Inventory inv = p.getInventory();
        switch (r.clock.phase()) {
            case LOAD_START -> {
                if (!r.clock.perRound()) {
                    while (GunLogic.internalFree(def, s) > 0 && (r.round = nextRound(p, def, r.round)) != null) {
                        int n = new PlayerRounds(inv.player).take(r.round, GunLogic.internalFree(def, s));
                        s = GunLogic.loadInternal(def, s, r.round, n);
                    }
                    set(gun, armed, s);
                } else if (r.clock.chamber() && (r.round = nextRound(p, def, r.round)) != null) {
                    new PlayerRounds(inv.player).take(r.round, 1);
                    s = s.withSpent(0).withChamber(Optional.of(r.round), Bolt.READY);
                    set(gun, armed, s);
                }
                ServerGunFx.action(p, r.clock.afterStart(def, !r.clock.chamber()
                        || GunLogic.internalFree(def, s) > 0 && nextRound(p, def, r.round) != null));
                return false;
            }
            case LOAD_LOOP -> {
                r.round = nextRound(p, def, r.round);
                if (r.round != null && GunLogic.internalFree(def, s) > 0) {
                    new PlayerRounds(inv.player).take(r.round, 1);
                    s = GunLogic.loadInternal(def, s, r.round, 1);
                }
                s = s.withSpent(0);
                set(gun, armed, s);
                ServerGunFx.action(p, r.clock.afterLoop(def,
                        GunLogic.internalFree(def, s) > 0 && nextRound(p, def, r.round) != null));
                return false;
            }
            case LOAD_END -> {
                GunState end = s.withSpent(0);
                set(gun, armed, autoChamber(def, r.manualCharge) ? GunLogic.chamberIfEmpty(def, end) : end);
                return true;
            }
            default -> throw new IllegalStateException(r.clock.phase().name());
        }
    }

    public static Optional<Kind> running(ServerPlayer p) {
        return Optional.ofNullable(RUNNING.get(p)).map(r -> r.kind);
    }

    private static boolean autoChamber(GunDef def, boolean manualCharge) {
        return !(manualCharge && def.action() == GunDef.Action.CLOSED);
    }
}
