package com.wf.mineassault.gun;

import com.wf.mineassault.attach.Fit;
import com.wf.mineassault.pack.def.*;
import com.wf.mineassault.pack.def.GunDef.Action;
import com.wf.mineassault.wear.WearMath;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.barrel.api.BarrelState;
import com.wf.wflib.magazine.api.MagContents;
import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Function;

/** Gun state transitions; pure over defs + state. */
public final class GunLogic {
    private GunLogic() {
    }

    /** {@code misfire}: trigger pulled, nothing happened: {@code round} = the one that stayed, {@code after} unchanged. */
    public record Shot(ResourceLocation round, GunState after, boolean misfire) {
        public Shot(ResourceLocation round, GunState after) {
            this(round, after, false);
        }
    }

    /** {@code ejected}: live round thrown out of the chamber, or null. */
    public record Cycled(@Nullable ResourceLocation ejected, GunState after) {
    }

    public record Swapped(Optional<MagRef> ejected, GunState after) {
    }

    /**
     * Empty; slot defaults fitted; {@code fireModes[0]}. Disposable: full of {@code defaultVariant(calibres[0])},
     * chambered.
     */
    public static GunState initial(GunDef def, Function<ResourceLocation, Item> items,
                                   Function<ResourceLocation, AttachmentDef> attachments,
                                   Function<ResourceLocation, ResourceLocation> defaultVariant) {
        Map<Slot, Mount> att = new TreeMap<>();
        defaults(def, def.slots(), List.of(), att, items, attachments);
        GunState s = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                def.fireModes().getFirst(), att);
        if (def.disposable() == null) {
            return s;
        }
        GunDef.Feed.Internal in = (GunDef.Feed.Internal) def.feed();
        return chamberIfEmpty(def, loadInternal(def, s, defaultVariant.apply(in.calibres().getFirst()), in.capacity()));
    }

    /** Slot defaults at {@code prefix}, each at its first free notch, then its own slots' defaults. */
    private static Map<Slot, Mount> defaults(GunDef gun, Map<Slot, GunDef.SlotDef> slots, List<Slot> prefix,
                                             Map<Slot, Mount> tree, Function<ResourceLocation, Item> items,
                                             Function<ResourceLocation, AttachmentDef> attachments) {
        for (Map.Entry<Slot, GunDef.SlotDef> e : slots.entrySet()) {
            Slot slot = e.getKey();
            GunDef.SlotDef sd = e.getValue();
            if (sd.defaultAttachment() == null) {
                continue;
            }
            Holder<Item> h = BuiltInRegistries.ITEM.wrapAsHolder(items.apply(sd.defaultAttachment()));
            List<Slot> path = new ArrayList<>(prefix);
            path.add(slot);
            // Rails are gun-level only => tree = the gun tree here.
            AttachmentDef a = attachments.apply(sd.defaultAttachment());
            int notch = sd.rail() == null ? 0 : Fit.firstNotch(gun, tree, path, a);
            if (notch < 0) {
                throw new IllegalStateException(gun.id() + ": default " + sd.defaultAttachment() + " fits no notch");
            }
            Map<Slot, Mount> kids = new TreeMap<>();
            defaults(gun, a.slots(), path, kids, items, attachments);
            tree.put(slot, new Mount(h, notch, 0, kids));
        }
        return tree;
    }

    public static boolean internalFeed(GunDef def) {
        return def.feed() instanceof GunDef.Feed.Internal;
    }

    /** Internal {@code cylinder} feed: fired cases stay chambered ({@link GunState#spent}). */
    public static boolean cylinder(GunDef def) {
        return def.feed() instanceof GunDef.Feed.Internal in && in.cylinder();
    }

    public static boolean acceptsMagazine(GunDef gun, MagazineDef mag) {
        return !internalFeed(gun) && gun.magazines().contains(mag.id());
    }

    /** Any variant of the magazine's calibre. */
    public static boolean acceptsRound(MagazineDef mag, AmmoVariant round) {
        return mag.calibre().equals(round.calibre());
    }

    public static boolean acceptsRound(GunDef gun, AmmoVariant round) {
        return gun.feed() instanceof GunDef.Feed.Internal in && in.calibres().contains(round.calibre());
    }

    /** Null: magazine feed with nothing seated. */
    @Nullable
    public static MagContents feed(GunDef def, GunState s) {
        return internalFeed(def) ? s.internal() : s.mag().map(MagRef::contents).orElse(null);
    }

    /** {@link MagRef#loose} belt fed dry => unseated (gun empty: next reload loads, nothing to remove). */
    private static GunState withFeed(GunDef def, GunState s, MagContents c) {
        if (internalFeed(def)) return s.withInternal(c);
        MagRef m = s.mag().orElseThrow();
        return s.withMag(c.isEmpty() && m.loose() ? Optional.empty() : Optional.of(m.with(c)));
    }

    /** Nothing to feed: internal empty, no magazine, or the seated coupled magazine's fed half dry. */
    private static boolean feedEmpty(GunDef def, GunState s) {
        return internalFeed(def) ? s.internal().isEmpty() : s.mag().map(m -> m.live() == 0).orElse(true);
    }

    /** Chamber + what the feed can still feed (coupled magazine: fed half only); cell: shots (held: 1 while any). */
    public static int roundsLeft(GunDef def, GunState s) {
        if (def.feed() instanceof GunDef.Feed.Cell c) {
            if (c.endless()) {
                return 1;
            }
            long units = Cells.stored(def, s);
            // held draw: a tick takes up to ceil(perSecond / 20); less than that left cannot fire (and must reload)
            // by the selected mode: a gun can have both a held beam and single shots
            long per = c.perShot() > 0 && !def.mechanics().effective(s.mode(), false).delivery().held() ? c.perShot()
                    : Math.max(1, (c.perSecond() + 19) / 20);
            return (int) Math.min(Integer.MAX_VALUE, units / per);
        }
        int f = internalFeed(def) ? s.internal().total() : s.mag().map(MagRef::live).orElse(0);
        return f + (s.chamber().isPresent() ? 1 : 0);
    }

    public static int internalFree(GunDef def, GunState s) {
        return ((GunDef.Feed.Internal) def.feed()).capacity() - s.internal().total();
    }

    /** Fire-path API. Null: cannot fire (empty, jammed, or manual action not cycled). */
    @Nullable
    public static Shot consume(GunDef def, GunState s) {
        if (s.bolt() == Bolt.JAMMED) {
            return null;
        }
        if (def.feed() instanceof GunDef.Feed.Cell c) {
            GunState after = c.round() == null ? null : drain(def, s, c.perShot());
            return after == null ? null : new Shot(c.round(), after);
        }
        return switch (def.action()) {
            case OPEN -> {
                MagContents f = feed(def, s);
                yield feedEmpty(def, s) ? null : new Shot(f.top(), withFeed(def, s, f.pop())
                        .withSpent(s.spent() + (cylinder(def) ? 1 : 0)));
            }
            case CLOSED -> s.chamber().isEmpty() ? null
                    : new Shot(s.chamber().get(), chamberIfEmpty(def, s.withChamber(Optional.empty(), Bolt.READY)));
            case MANUAL -> s.chamber().isEmpty() || s.bolt() != Bolt.READY ? null
                    : new Shot(s.chamber().get(), s.withChamber(Optional.empty(), Bolt.SPENT));
        };
    }

    /**
     * {@link #consume} + one round's heat at game tick {@code now} + rolls on {@code seed} (both sides, same seed =>
     * same verdict). {@code durability} ({@link Durability#on}): misfire roll on {@code trigger_group} first (nothing
     * consumed); part wear + suppressor wear applied; jam chance = heat + barrel wear + worn jam roles. Off: heat only.
     * Jam only with a next round to stop on; manual action never.
     */
    @Nullable
    public static Shot fire(GunDef def, GunState s, long now, long seed, boolean durability) {
        Shot sh = consume(def, s);
        if (sh == null) {
            return null;
        }
        Maintenance m = def.maintenance();
        if (durability && WearMath.misfireUnit(seed) < PartWear.misfireChance(m, s)) {
            return new Shot(sh.round(), s, true);
        }
        BarrelState b = Durability.heatOnly(s.barrel(), s.barrel().fired(def.barrel(), now), durability);
        GunState after = sh.after().withBarrel(b);
        float jam;
        if (durability) {
            after = PartWear.foul(m, PartWear.apply(m, after,
                    m.wear() / Math.max(Stats.eval(after, AttachmentDef.Stat.DURABILITY, 1), MIN_DURABILITY)));
            after = after.withTree(Durability.wearSuppressors(after.attachments(), m.fragility()));
            jam = WearMath.any(after.barrel().jamChance(def.barrel()), PartWear.jamChance(m, after));
        } else {
            jam = Durability.effective(b, false).jamChance(def.barrel());
        }
        if (def.action() != Action.MANUAL && roundsLeft(def, after) > 0 && unit(seed) < jam) {
            after = after.withChamber(after.chamber(), Bolt.JAMMED);
        }
        return new Shot(sh.round(), after);
    }

    /** Attachment {@code durability} floor: wear per shot x at most 100. */
    static final float MIN_DURABILITY = 0.01F;

    /** {@code [0, 1)} from a shot seed, independent of the spread draw. */
    static double unit(long seed) {
        return (HashCommon.murmurHash3(seed ^ 0x6A616DL) >>> 11) * 0x1.0p-53;
    }

    /** Seated cell less {@code units}; null => fewer held. */
    @Nullable
    public static GunState drain(GunDef def, GunState s, long units) {
        GunDef.Feed.Cell c = (GunDef.Feed.Cell) def.feed();
        if (c.endless()) {
            return s;
        }
        if (s.cell().isEmpty() || Cells.stored(c, s.cell().get().stack()) < units) {
            return null;
        }
        return units == 0 ? s
                : s.withCell(Optional.of(new CellRef(Cells.drained(c, s.cell().get().stack(), units))));
    }

    /** Stoppage cleared: closed / manual chambered round lost, next chambered; open: top feed round lost. */
    public static GunState clearJam(GunDef def, GunState s) {
        if (s.bolt() != Bolt.JAMMED) {
            throw new IllegalArgumentException(def.id() + ": not jammed");
        }
        if (def.action() == Action.OPEN) {
            GunState ready = s.withChamber(Optional.empty(), Bolt.READY);
            return feedEmpty(def, ready) ? ready : withFeed(def, ready, feed(def, ready).pop());
        }
        return chamberIfEmpty(def, s.withChamber(Optional.empty(), Bolt.READY));
    }

    /** Non-open action, chamber empty, feed not empty => top round chambered, bolt READY. */
    public static GunState chamberIfEmpty(GunDef def, GunState s) {
        if (def.action() == Action.OPEN || s.chamber().isPresent() || feedEmpty(def, s)) {
            return s;
        }
        MagContents f = feed(def, s);
        return withFeed(def, s, f.pop()).withChamber(Optional.of(f.top()), Bolt.READY);
    }

    /** Manual action: live round ejected, next chambered, bolt READY. */
    public static Cycled cycle(GunDef def, GunState s) {
        if (def.action() != Action.MANUAL) {
            throw new IllegalArgumentException(def.id() + ": cycle on " + def.action().key() + " action");
        }
        GunState open = s.withChamber(Optional.empty(), Bolt.READY);
        return new Cycled(s.chamber().orElse(null), chamberIfEmpty(def, open));
    }

    /** Charging handle: live round ejected, closed bolt chambers next, bolt READY. */
    public static Cycled charge(GunDef def, GunState s) {
        if (def.action() == Action.MANUAL) {
            throw new IllegalArgumentException(def.id() + ": charge on " + def.action().key() + " action");
        }
        GunState open = s.withChamber(Optional.empty(), Bolt.READY);
        return new Cycled(s.chamber().orElse(null), chamberIfEmpty(def, open));
    }

    /** Rotor turned by a motor: no bolt to cock. */
    public static boolean powered(GunDef def) {
        return def.fireModes().stream().anyMatch(m -> def.mechanics().trigger(m) instanceof Mechanics.Trigger.Windup);
    }

    /** reloadTactical vs reloadEmpty: open bolt => seated mag not empty; else chambered. Cell: one seated. */
    public static boolean tactical(GunDef def, GunState s) {
        if (def.cellFeed()) {
            return s.cell().isPresent();
        }
        return def.action() == Action.OPEN ? !feedEmpty(def, s) : s.chamber().isPresent();
    }

    /** Candidate differs from the seated mag (AP swap on a full mag allowed); empty candidates refused. */
    public static boolean canSwapTo(GunDef def, GunState s, MagRef in) {
        return acceptsMagazine(def, in.def()) && !s.mag().equals(Optional.of(in));
    }

    public static Swapped swap(GunDef def, GunState s, MagRef in) {
        return swap(def, s, in, true);
    }

    public static Swapped swap(GunDef def, GunState s, MagRef in, boolean chamber) {
        if (!canSwapTo(def, s, in)) {
            throw new IllegalArgumentException(def.id() + ": cannot swap to " + in.item().getRegisteredName());
        }
        GunState seated = s.withMag(Optional.of(in.seated()));
        return new Swapped(s.mag(), chamber ? chamberIfEmpty(def, seated) : seated);
    }

    /** reloadQuick: seated coupled magazine's fed half dry, another holding rounds. */
    public static boolean quick(GunDef def, GunState s) {
        return !internalFeed(def) && s.mag().map(MagRef::flippable).orElse(false);
    }

    /** Next half with rounds feeds, chambered if empty. */
    public static GunState flip(GunDef def, GunState s) {
        return flip(def, s, true);
    }

    public static GunState flip(GunDef def, GunState s, boolean chamber) {
        if (!quick(def, s)) {
            throw new IllegalArgumentException(def.id() + ": nothing to flip");
        }
        GunState seated = s.withMag(Optional.of(s.mag().orElseThrow().seated()));
        return chamber ? chamberIfEmpty(def, seated) : seated;
    }

    /** Magazine removed; chamber kept. */
    public static Swapped unloadMag(GunState s) {
        return new Swapped(s.mag(), s.withMag(Optional.empty()));
    }

    public static GunState loadInternal(GunDef def, GunState s, ResourceLocation round, int n) {
        int cap = ((GunDef.Feed.Internal) def.feed()).capacity();
        return s.withInternal(s.internal().loadTop(round, n, cap));
    }

    public static GunState nextMode(GunDef def, GunState s) {
        List<GunDef.FireMode> modes = def.fireModes();
        return s.withMode(modes.get((modes.indexOf(s.mode()) + 1) % modes.size()));
    }
}
