package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Timed action a {@link GunActions.Kind} request runs on the armed weapon: server start ({@link GunActions#start}) and
 * client prediction ({@code KeyLogic}). Gate ({@link Gates}), timers, effects: callers'.
 */
public final class ActionAdmission {
    /** Read lazily. */
    public interface Facts {
        boolean offhandEmpty();

        int acceptedRounds(GunDef def);

        /** {@link GunActions#magazineSlot}. */
        int magazineSlot(GunDef def, GunState s, int magSlot);

        /** {@link GunActions#bestCell}. */
        int cellSlot(GunDef def, GunState s);

        MagRef magazine(int slot);

        @Nullable
        Service.Pick servicePick(GunDef def, GunState s);

        /** Inventory slot; -1 none. */
        int cleaningKit();

        boolean spareBarrel(GunDef def);
    }

    public sealed interface Plan {
    }

    /** Ends the running per-round load after the round in hand. */
    public record StopLoad() implements Plan {
    }

    /** MODE, CYCLE, UNLOAD, UNJAM, BARREL: one headline clip, one timer. */
    public record Clip(GunActions.Kind kind, GunAction clip, int ticks) implements Plan {
    }

    /** CLEAN ({@code slot}: kit), SERVICE ({@code slot}: spare part): off-hand job, {@code service} clip held. */
    public record Job(GunActions.Kind kind, int slot, @Nullable PartRole role, int ticks) implements Plan {
    }

    /**
     * Internal feed. {@code loops}: per-round load loops the stock allows; 0 => bulk. {@code chamber}: first round goes
     * to the empty chamber ({@code loadStartEmpty}).
     */
    public record Load(int loops, boolean chamber) implements Plan {
    }

    /** Coupled-magazine flip. */
    public record Quick() implements Plan {
    }

    /** {@link GunActions#magazineSteps} with {@code incoming}. */
    public record Swap(int slot, MagRef incoming) implements Plan {
    }

    /** Cell feed: seated cell swapped for inventory {@code slot}'s. */
    public record Cell(int slot) implements Plan {
    }

    private ActionAdmission() {
    }

    /**
     * {@code running}: running action's clip now ({@code LOAD_START} / {@code LOAD_LOOP} => stoppable), null idle;
     * {@code magSlot}: RELOAD inventory slot, {@code < 0} => {@link GunActions#bestMagazine}. Null => refused.
     */
    @Nullable
    public static Plan plan(GunActions.Kind kind, Underbarrel.Armed armed, @Nullable GunAction running, Facts f,
                            int magSlot) {
        GunDef d = armed.def();
        GunState s = armed.state();
        if (kind == GunActions.Kind.RELOAD && (running == GunAction.LOAD_START || running == GunAction.LOAD_START_EMPTY
                || running == GunAction.LOAD_LOOP)) {
            return perRound(d) ? new StopLoad() : null;
        }
        if (kind == GunActions.Kind.RELOAD && s.bolt() == Bolt.JAMMED) {
            kind = GunActions.Kind.UNJAM;
        }
        if (d.disposable() != null && (kind == GunActions.Kind.RELOAD || kind == GunActions.Kind.UNLOAD)) {
            return null;
        }
        return switch (kind) {
            case MODE -> d.fireModes().size() < 2 ? null : clip(kind, d, GunAction.MODE_SWITCH);
            case CYCLE -> d.action() != GunDef.Action.MANUAL ? null : clip(kind, d, GunAction.CYCLE);
            case CHARGE -> d.action() == GunDef.Action.MANUAL ? null : clip(kind, d, GunAction.CHARGE);
            case UNLOAD -> {
                if (d.cellFeed()) {
                    yield s.cell().isEmpty() ? null : clip(kind, d, GunAction.UNLOAD);
                }
                boolean internal = GunLogic.internalFeed(d);
                if (internal ? s.internal().isEmpty() && !(GunLogic.cylinder(d) && s.spent() > 0) : s.mag().isEmpty()) {
                    yield null;
                }
                GunAction special = internal ? null : !GunActions.seatedBoxed(s) ? GunAction.BELT_REMOVE
                        : s.mag().orElseThrow().contents().isEmpty() ? GunAction.UNLOAD_EMPTY : null;
                yield clip(kind, d, special != null && ActionTimes.has(d, special) ? special : GunAction.UNLOAD);
            }
            case UNJAM -> s.bolt() != Bolt.JAMMED ? null
                    : new Clip(kind, GunAction.UNJAM, ActionTimes.ticks(d, GunActions.UNJAM));
            case BARREL -> armed.under() || !d.maintenance().modularBarrel() || !f.spareBarrel(d) ? null
                    : clip(kind, d, GunAction.BARREL_CHANGE);
            case CLEAN -> {
                int kit = armed.under() || !f.offhandEmpty() || !Cleaning.needed(d, s) ? -1 : f.cleaningKit();
                yield kit < 0 ? null : new Job(kind, kit, null, Cleaning.TICKS);
            }
            case SERVICE -> {
                Service.Pick pick = armed.under() || !f.offhandEmpty() ? null : f.servicePick(d, s);
                yield pick == null ? null : new Job(kind, pick.slot(), pick.role(), Service.ticks(d, pick.role()));
            }
            case RELOAD -> reload(d, s, f, magSlot);
        };
    }

    @Nullable
    private static Plan reload(GunDef d, GunState s, Facts f, int magSlot) {
        if (d.cellFeed()) {
            int slot = f.cellSlot(d, s);
            return slot < 0 ? null : new Cell(slot);
        }
        if (GunLogic.internalFeed(d)) {
            int room = GunLogic.internalFree(d, s);
            boolean chamber = s.chamber().isEmpty() && perRound(d) && ActionTimes.has(d, GunAction.LOAD_START_EMPTY);
            int have = room == 0 && !chamber ? 0 : f.acceptedRounds(d);
            return have == 0 ? null : new Load(perRound(d) ? Math.min(room, have - (chamber ? 1 : 0)) : 0, chamber);
        }
        if (GunLogic.quick(d, s)) {
            return new Quick();
        }
        int slot = f.magazineSlot(d, s, magSlot);
        return slot < 0 ? null : new Swap(slot, f.magazine(slot));
    }

    private static Clip clip(GunActions.Kind kind, GunDef d, GunAction a) {
        return new Clip(kind, a, ActionTimes.ticks(d, a));
    }

    /** Internal feed loading round by round: stoppable, client loops. */
    public static boolean perRound(GunDef d) {
        return d.feed() instanceof GunDef.Feed.Internal in && in.perRound()
                && (ActionTimes.has(d, GunAction.LOAD_LOOP) || !ActionTimes.has(d, GunAction.LOAD_START));
    }

    /** Off hand + main inventory. */
    public static int acceptedRounds(Inventory inv, GunDef def) {
        int n = 0;
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack st = i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
            AmmoVariant v = AmmoItems.variantOf(st);
            if (v != null && GunLogic.acceptsRound(def, v)) {
                n += st.getCount();
            }
        }
        return n;
    }

    /** Inventory of {@code p}, both sides. */
    public static class PlayerFacts implements Facts {
        protected final Player p;

        public PlayerFacts(Player p) {
            this.p = p;
        }

        @Override
        public boolean offhandEmpty() {
            return p.getOffhandItem().isEmpty();
        }

        @Override
        public int acceptedRounds(GunDef def) {
            return ActionAdmission.acceptedRounds(p.getInventory(), def);
        }

        @Override
        public int magazineSlot(GunDef def, GunState s, int magSlot) {
            return GunActions.magazineSlot(p.getInventory(), def, s, magSlot);
        }

        @Override
        public int cellSlot(GunDef def, GunState s) {
            return GunActions.bestCell(p.getInventory(), def, s);
        }

        @Override
        public MagRef magazine(int slot) {
            return Guns.magRef(p.getInventory().items.get(slot));
        }

        @Override
        public Service.Pick servicePick(GunDef def, GunState s) {
            return Service.pick(def, s, p.getInventory().items);
        }

        @Override
        public int cleaningKit() {
            return Cleaning.kit(p.getInventory().items);
        }

        @Override
        public boolean spareBarrel(GunDef def) {
            return GunActions.spare(p, def) != null;
        }
    }
}
