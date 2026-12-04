package com.wf.mineassault.gun;

import com.wf.mineassault.fx.ServerGunFx;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.wear.PartRole;
import net.minecraft.network.chat.Component;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.PlayerRounds;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Timed gun actions on the held gun's armed weapon ({@link Underbarrel}), server thread only. Effect applies when the
 * timer ends, or a one-step magazine reload at its {@link GunDef#commits} point; switching slot, item or armed weapon,
 * death, removal => cancelled, nothing applied unless committed.
 */
public final class GunActions {
    /**
     * {@code RELOAD} on a jammed weapon runs {@code UNJAM}; {@code BARREL}: self barrel change, host weapon,
     * {@code maintenance.modularBarrel} only; {@code SERVICE}: field part swap ({@link Service}), host weapon, off hand
     * empty;
     * {@code CLEAN}: field cleaning ({@link Cleaning}), host weapon, off hand empty, kit in the inventory.
     */
    public enum Kind {RELOAD, UNLOAD, CYCLE, MODE, UNJAM, BARREL, SERVICE, CLEAN}

    /** {@code CANCELLED}: co-op step on the holder's gun ended unfinished. {@code STOPPING}: per-round load ends early. */
    public enum Result {STARTED, DONE, BUSY, NO_GUN, REFUSED, CANCELLED, STOPPING}

    private enum Phase {MAIN, LOAD_START, LOAD_LOOP, LOAD_END}

    private static final class Running {
        final Kind kind;
        final int slot;
        final Item gun;
        /** Armed weapon at start: the underbarrel. */
        boolean under;
        Phase phase;
        int left;
        /** RELOAD, magazine feed: inventory slot + stack at start. */
        int magSlot = -1;
        ItemStack magSnapshot = ItemStack.EMPTY;
        /** RELOAD, coupled magazine: flip to the next half. */
        boolean quick;
        /** RELOAD, internal feed. */
        boolean perRound;
        /** Per-round load: RELOAD again => loadEnd after the round in hand (none from loadStart). */
        boolean stop;
        @Nullable
        ResourceLocation round;
        /** UNLOAD: the played action; {@link GunAction#BELT_REMOVE} for a boxless seated belt. */
        GunAction unloadAction = GunAction.UNLOAD;
        /** MAIN magazine reload: steps after the first, broadcast when {@link #left} reaches {@link #stepLeft}. */
        List<GunAction> steps = List.of();
        int[] stepLeft = {};
        int nextStep;
        /** RELOAD swap / flip applied when {@link #left} reaches it; {@code < 0} => at the end. */
        int commitLeft = -1;
        boolean committed;
        /** SERVICE: role + spare slot + stack at start. */
        @Nullable
        PartRole role;
        int partSlot = -1;
        ItemStack partSnapshot = ItemStack.EMPTY;

        Running(Kind kind, int slot, Item gun, Phase phase, int left) {
            this.kind = kind;
            this.slot = slot;
            this.gun = gun;
            this.phase = phase;
            this.left = left;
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
        ItemStack held = p.getMainHandItem();
        if (!(held.getItem() instanceof GunItem g) || Gates.inactive(p)) {
            return Result.NO_GUN;
        }
        Running running = RUNNING.get(p);
        if (kind == Kind.RELOAD && running != null && running.kind == Kind.RELOAD && running.perRound
                && (running.phase == Phase.LOAD_START || running.phase == Phase.LOAD_LOOP)) {
            running.stop = true;
            return Result.STOPPING;
        }
        if (running != null || Switching.busy(p) || Busy.others(p)) {
            return Result.BUSY;
        }
        if (Gates.blocked(p)) {
            return Result.REFUSED;
        }
        Underbarrel.Armed armed = Underbarrel.armed(g.def(), Guns.state(held));
        GunDef def = armed.def();
        GunState s = armed.state();
        if (kind == Kind.RELOAD && s.bolt() == Bolt.JAMMED) {
            kind = Kind.UNJAM;
        }
        if (def.disposable() != null && (kind == Kind.RELOAD || kind == Kind.UNLOAD)) {
            return Result.REFUSED;
        }
        Running r = switch (kind) {
            case MODE -> def.fireModes().size() < 2 ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.MODE_SWITCH));
            case CYCLE -> def.action() != GunDef.Action.MANUAL ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.CYCLE));
            case UNLOAD -> {
                if (GunLogic.internalFeed(def) ? s.internal().isEmpty() : s.mag().isEmpty()) {
                    yield null;
                }
                GunAction a = !GunLogic.internalFeed(def) && !seatedBoxed(s) && ActionTimes.has(def, GunAction.BELT_REMOVE)
                        ? GunAction.BELT_REMOVE : GunAction.UNLOAD;
                Running run = main(kind, p, g, ActionTimes.ticks(def, a));
                run.unloadAction = a;
                yield run;
            }
            case RELOAD -> GunLogic.internalFeed(def) ? startLoad(p, g, def, s) : startSwap(p, g, def, s, magSlot);
            case UNJAM -> s.bolt() != Bolt.JAMMED ? null : main(kind, p, g, ActionTimes.ticks(def, UNJAM));
            case BARREL -> armed.under() || !def.maintenance().modularBarrel() || spare(p, def) == null ? null
                    : main(kind, p, g, ActionTimes.ticks(def, GunAction.BARREL_CHANGE));
            case CLEAN -> {
                int kit = Cleaning.kit(p.getInventory().items);
                if (armed.under() || !p.getOffhandItem().isEmpty() || kit < 0 || !Cleaning.needed(def, s)) {
                    yield null;
                }
                Running run = main(kind, p, g, Cleaning.TICKS);
                run.partSlot = kit;
                run.partSnapshot = p.getInventory().items.get(kit).copy();
                yield run;
            }
            case SERVICE -> {
                Service.Pick pick = armed.under() || !p.getOffhandItem().isEmpty() ? null
                        : Service.pick(def, s, p.getInventory().items);
                if (pick == null) {
                    yield null;
                }
                Running run = main(kind, p, g, Service.ticks(def, pick.role()));
                run.role = pick.role();
                run.partSlot = pick.slot();
                run.partSnapshot = p.getInventory().items.get(pick.slot()).copy();
                yield run;
            }
        };
        if (r == null) {
            return Result.REFUSED;
        }
        r.under = armed.under();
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
            case UNLOAD -> r.unloadAction;
            case UNJAM -> GunAction.UNJAM;
            case BARREL -> GunAction.BARREL_CHANGE;
            case SERVICE, CLEAN -> GunAction.SERVICE;
            case RELOAD -> r.phase != Phase.MAIN ? GunAction.LOAD_START
                    : r.quick ? GunAction.RELOAD_QUICK
                    : r.steps.getFirst();
        };
    }

    /** Coolest spare barrel of {@code def}'s quick-change type in {@code p}'s inventory, else null. */
    @Nullable
    public static ItemStack spare(Player p, GunDef def) {
        return def.barrel().type().map(t -> Barrels.coolest(p.getInventory().items, t, p.level().getGameTime()))
                .orElse(null);
    }

    private static Running main(Kind kind, ServerPlayer p, GunItem g, int ticks) {
        return new Running(kind, p.getInventory().selected, g, Phase.MAIN, ticks);
    }

    @Nullable
    private static Running startSwap(ServerPlayer p, GunItem g, GunDef def, GunState s, int magSlot) {
        if (GunLogic.quick(def, s)) {
            Running r = main(Kind.RELOAD, p, g, ActionTimes.ticks(def, QUICK));
            r.quick = true;
            r.commitLeft = commitLeft(def, r.left, QUICK);
            return r;
        }
        Inventory inv = p.getInventory();
        int slot = magazineSlot(inv, def, s, magSlot);
        if (slot < 0) {
            return null;
        }
        MagazineDef incomingDef = Guns.magRef(inv.items.get(slot)).def();
        List<GunAction> steps = magazineSteps(def, s, MagFill.contents(inv.items.get(slot)).total(),
                seatedBoxed(s), incomingDef.display().model() != null);
        int[] ends = new int[steps.size()];
        int ticks = 0;
        for (int i = 0; i < ends.length; i++) {
            ends[i] = ticks += stepTicks(def, steps.get(i));
        }
        Running r = main(Kind.RELOAD, p, g, ticks);
        r.steps = steps;
        r.stepLeft = new int[steps.size()];
        for (int i = 1; i < ends.length; i++) {
            r.stepLeft[i] = ticks - ends[i - 1];
        }
        r.nextStep = 1;
        r.commitLeft = commitLeft(def, ticks, steps.getFirst() == GunAction.RELOAD_EMPTY
                ? new GunAction[]{GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL} : new GunAction[]{steps.getFirst()});
        if (r.commitLeft < 0 && steps.size() > 1) {
            // RELOAD_TACTICAL/RELOAD_EMPTY split off its box-in half (magInTactical/magInEmpty): the commit lives there.
            GunAction second = steps.get(1);
            if ((second == GunAction.MAG_IN_TACTICAL || second == GunAction.MAG_IN_EMPTY)
                    && ActionTimes.has(def, second)) {
                Float t = def.commits().get(second);
                if (t != null) {
                    r.commitLeft = Math.max(0, ticks - ends[0] - Math.round(t * 20));
                }
            }
        }
        int beltFeed = steps.indexOf(GunAction.BELT_FEED);
        if (beltFeed >= 0 && r.commitLeft < 0) {
            r.commitLeft = r.stepLeft[beltFeed];
        }
        r.magSlot = slot;
        r.magSnapshot = inv.items.get(slot).copy();
        return r;
    }

    /** Seated magazine has a {@link MagazineDef.Display#model}, i.e. a box to show coming out; none seated => false. */
    public static boolean seatedBoxed(GunState s) {
        return s.mag().map(m -> m.def().display().model() != null).orElse(false);
    }

    /**
     * Magazine-feed reload (not quick) from {@code s} with a magazine of {@code incoming} rounds: played in order,
     * server timer = sum of {@link #stepTicks}. {@code beltFeed} authored + {@code incoming > 0} => after the load /
     * swap. Chamber left empty + {@code charge} authored => {@code charge} last, unless {@code reloadEmpty} is.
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
        boolean charge = ActionTimes.has(def, GunAction.CHARGE) && def.action() != GunDef.Action.OPEN
                && s.chamber().isEmpty();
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
        } else if (seatedBoxed && GunLogic.tactical(def, s)) {
            steps.add(GunAction.RELOAD_TACTICAL);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_TACTICAL)) steps.add(GunAction.MAG_IN_TACTICAL);
            charge = false;
        } else if (charge && !ActionTimes.has(def, GunAction.RELOAD_EMPTY)) {
            steps.add(GunAction.RELOAD_TACTICAL);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_TACTICAL)) steps.add(GunAction.MAG_IN_TACTICAL);
        } else {
            steps.add(GunAction.RELOAD_EMPTY);
            if (incomingBoxed && ActionTimes.has(def, GunAction.MAG_IN_EMPTY)) steps.add(GunAction.MAG_IN_EMPTY);
            charge = false;
        }
        if (feed) steps.add(GunAction.BELT_FEED);
        if (charge) steps.add(GunAction.CHARGE);
        return steps;
    }

    /** Ticks left at the commit of the first animated of {@code chain}; none authored => -1. */
    private static int commitLeft(GunDef def, int ticks, GunAction... chain) {
        for (GunAction a : chain) {
            if (ActionTimes.has(def, a)) {
                Float t = def.commits().get(a);
                return t == null ? -1 : Math.max(0, ticks - Math.round(t * 20));
            }
        }
        return -1;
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
        if (prefer != null && new PlayerRounds(inv.player).count(prefer) > 0) {
            return prefer;
        }
        return new PlayerRounds(inv.player).first(d -> GunLogic.acceptsRound(def, d));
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
                    || p.getMainHandItem().getItem() != r.gun
                    || Underbarrel.selected(Guns.state(p.getMainHandItem())) != null != r.under
                    || --r.left <= 0 && advance(p, r)) {
                it.remove();
            } else {
                if (!r.committed && r.left <= r.commitLeft) {
                    commit(p, r);
                }
                if (r.nextStep < r.steps.size() && r.left <= r.stepLeft[r.nextStep]) {
                    ServerGunFx.action(p, r.steps.get(r.nextStep++));
                }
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
                case UNJAM -> {
                    if (s.bolt() == Bolt.JAMMED) {
                        set(gun, armed, GunLogic.clearJam(def, s));
                    }
                    return true;
                }
                case BARREL -> {
                    ItemStack spare = spare(p, def);
                    if (spare != null) {
                        long now = p.level().getGameTime();
                        set(gun, armed, s.withBarrel(Barrels.exchange(spare, Optional.empty(), s.barrel().at(def.barrel(), now), now).state()));
                        p.getInventory().setChanged();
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
                    if (GunLogic.internalFeed(def)) {
                        set(gun, armed, s.withInternal(MagContents.EMPTY));
                        new PlayerRounds(p).give(s.internal().runs());
                    } else {
                        GunLogic.Swapped u = GunLogic.unloadMag(s);
                        set(gun, armed, u.after());
                        MagazineActions.ejected(u.ejected().orElse(null)).forEach(st -> p.getInventory().placeItemBackInInventory(st));
                    }
                    return true;
                }
                case RELOAD -> {
                    if (r.quick || r.phase == Phase.MAIN) {
                        if (!r.committed) {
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

    /** RELOAD MAIN: the flip / swap, once. */
    private static void commit(ServerPlayer p, Running r) {
        r.committed = true;
        ItemStack gun = p.getMainHandItem();
        Underbarrel.Armed armed = Underbarrel.armed(((GunItem) gun.getItem()).def(), Guns.state(gun));
        if (!r.quick) {
            finishSwap(p, r, gun, armed);
        } else if (GunLogic.quick(armed.def(), armed.state())) {
            set(gun, armed, GunLogic.flip(armed.def(), armed.state()));
        }
    }

    private static void finishSwap(ServerPlayer p, Running r, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        GunState s = armed.state();
        Inventory inv = p.getInventory();
        ItemStack cand = inv.items.get(r.magSlot);
        if (!ItemStack.matches(cand, r.magSnapshot) || !fits(def, s, cand)) {
            return;
        }
        GunLogic.Swapped sw = GunLogic.swap(def, s, Guns.magRef(cand));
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

    /** Internal feed: loadStart -> loadLoop per round -> loadEnd -> chamber. True => done. */
    private static boolean loadPhase(ServerPlayer p, Running r, ItemStack gun, Underbarrel.Armed armed) {
        GunDef def = armed.def();
        GunState s = armed.state();
        Inventory inv = p.getInventory();
        switch (r.phase) {
            case LOAD_START -> {
                if (r.perRound && r.stop) {
                    toEnd(r, def);
                    ServerGunFx.action(p, GunAction.LOAD_END);
                    return false;
                }
                if (r.perRound) {
                    r.phase = Phase.LOAD_LOOP;
                    r.left = loadTicks(def, GunAction.LOAD_LOOP);
                    ServerGunFx.action(p, GunAction.LOAD_LOOP);
                    return false;
                }
                while (GunLogic.internalFree(def, s) > 0 && (r.round = nextRound(inv, def, r.round)) != null) {
                    int n = new PlayerRounds(inv.player).take(r.round, GunLogic.internalFree(def, s));
                    s = GunLogic.loadInternal(def, s, r.round, n);
                }
                set(gun, armed, s);
                toEnd(r, def);
                ServerGunFx.action(p, GunAction.LOAD_END);
                return false;
            }
            case LOAD_LOOP -> {
                r.round = nextRound(inv, def, r.round);
                if (r.round != null && GunLogic.internalFree(def, s) > 0) {
                    new PlayerRounds(inv.player).take(r.round, 1);
                    s = GunLogic.loadInternal(def, s, r.round, 1);
                    set(gun, armed, s);
                }
                if (!r.stop && GunLogic.internalFree(def, s) > 0 && nextRound(inv, def, r.round) != null) {
                    r.left = loadTicks(def, GunAction.LOAD_LOOP);
                    ServerGunFx.action(p, GunAction.LOAD_LOOP);
                } else {
                    toEnd(r, def);
                    ServerGunFx.action(p, GunAction.LOAD_END);
                }
                return false;
            }
            case LOAD_END -> {
                set(gun, armed, GunLogic.chamberIfEmpty(def, s));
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
