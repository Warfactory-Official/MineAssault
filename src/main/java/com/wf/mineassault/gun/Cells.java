package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.WFRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Cell feeds ({@link GunDef.Feed.Cell}): units in a container item, both sides. */
public final class Cells {
    /** Energy in an item; first source answering wins. */
    public interface EnergySource {
        /** Units held; -1 => not this source's item. */
        long stored(ItemStack s);

        long capacity(ItemStack s);

        /** Copy with {@code units} (<= {@link #stored}) taken. */
        ItemStack drained(ItemStack s, long units);

        /** What a seated {@code s} taken out of the gun gives back. */
        default List<ItemStack> returned(ItemStack s) {
            return List.of(s);
        }
    }

    /** Fluid in an item; first source answering wins. */
    public interface FluidSource {
        /** Contents; null => not this source's item; empty => none. */
        @Nullable
        FluidStack contents(ItemStack s);

        /** mB. */
        int capacity(ItemStack s);

        /** Copy with {@code mb} (<= contents) taken. */
        ItemStack drained(ItemStack s, int mb);
    }

    public static final WFRegistry<EnergySource> ENERGY = WFRegistry.create("mineassault:energy_sources");
    public static final WFRegistry<FluidSource> FLUID = WFRegistry.create("mineassault:fluid_sources");

    private Cells() {
    }

    /** NeoForge item energy / fluid handler. */
    static void registerBuiltIn() {
        ENERGY.register(MineAssault.id("neoforge"), new EnergySource() {
            @Override
            public long stored(ItemStack s) {
                IEnergyStorage e = s.getCapability(Capabilities.EnergyStorage.ITEM);
                return e == null ? -1 : e.getEnergyStored();
            }

            @Override
            public long capacity(ItemStack s) {
                return s.getCapability(Capabilities.EnergyStorage.ITEM).getMaxEnergyStored();
            }

            @Override
            public ItemStack drained(ItemStack s, long units) {
                ItemStack out = s.copy();
                IEnergyStorage e = out.getCapability(Capabilities.EnergyStorage.ITEM);
                int left = (int) units;
                while (left > 0) {
                    int got = e.extractEnergy(left, false);
                    if (got == 0) {
                        throw new IllegalStateException(s + ": refuses extraction of " + left);
                    }
                    left -= got;
                }
                return out;
            }
        });
        FLUID.register(MineAssault.id("neoforge"), new FluidSource() {
            @Nullable
            @Override
            public FluidStack contents(ItemStack s) {
                IFluidHandlerItem f = s.getCapability(Capabilities.FluidHandler.ITEM);
                if (f == null) {
                    return null;
                }
                FluidStack in = f.getTanks() == 0 ? FluidStack.EMPTY : f.getFluidInTank(0);
                // All-or-nothing containers (buckets) never drain per tick: not a cell.
                return in.isEmpty() || !f.drain(1, IFluidHandler.FluidAction.SIMULATE).isEmpty() ? in : null;
            }

            @Override
            public int capacity(ItemStack s) {
                return s.getCapability(Capabilities.FluidHandler.ITEM).getTankCapacity(0);
            }

            @Override
            public ItemStack drained(ItemStack s, int mb) {
                IFluidHandlerItem f = s.copy().getCapability(Capabilities.FluidHandler.ITEM);
                f.drain(mb, IFluidHandler.FluidAction.EXECUTE);
                return f.getContainer();
            }
        });
    }

    /** {@code accepts}: vanilla item tag or item ids. */
    public static boolean accepts(GunDef.Feed.Cell feed, ItemStack s) {
        return listed(feed, s) && (feed instanceof GunDef.Feed.Fluid f ? fluid(f, s) != null : energySource(s) != null);
    }

    private static boolean listed(GunDef.Feed.Cell feed, ItemStack s) {
        GunDef.Accepts a = feed.accepts();
        return !s.isEmpty() && (a.tag() != null ? s.is(TagKey.create(Registries.ITEM, a.tag()))
                : a.ids().contains(BuiltInRegistries.ITEM.getKey(s.getItem())));
    }

    /** Units in {@code s}: energy, or mB of an accepted fluid; an item the feed does not list (seated before it changed) => 0. */
    public static long stored(GunDef.Feed.Cell feed, ItemStack s) {
        if (!listed(feed, s)) {
            return 0;
        }
        if (feed instanceof GunDef.Feed.Fluid f) {
            FluidStack c = fluid(f, s);
            return c == null ? 0 : c.getAmount();
        }
        EnergySource e = energySource(s);
        return e == null ? 0 : e.stored(s);
    }

    public static ItemStack drained(GunDef.Feed.Cell feed, ItemStack s, long units) {
        if (feed instanceof GunDef.Feed.Fluid) {
            return fluidSource(s).drained(s, (int) units);
        }
        return energySource(s).drained(s, units);
    }

    /** {@link EnergySource#returned}; a fluid container as it is. */
    static List<ItemStack> returned(GunDef.Feed.Cell feed, ItemStack s) {
        EnergySource e = feed instanceof GunDef.Feed.Fluid ? null : energySource(s);
        return e == null ? List.of(s) : e.returned(s);
    }

    /** Fluid of an accepted canister; null => none / not in {@code fluids}. */
    @Nullable
    public static Fluid fluidOf(GunDef.Feed.Fluid feed, ItemStack s) {
        FluidStack c = fluid(feed, s);
        return c == null ? null : c.getFluid();
    }

    /** Seated cell's fill 0..1; none => 0. */
    public static float fill(GunDef def, GunState s) {
        if (s.cell().isEmpty()) {
            return 0;
        }
        GunDef.Feed.Cell feed = (GunDef.Feed.Cell) def.feed();
        ItemStack c = s.cell().get().stack();
        long cap = feed instanceof GunDef.Feed.Fluid ? fluidSource(c).capacity(c) : energySource(c).capacity(c);
        return cap <= 0 ? 0 : Math.clamp(stored(feed, c) / (float) cap, 0, 1);
    }

    /** Seated cell's units; none => 0. */
    public static long stored(GunDef def, GunState s) {
        return s.cell().map(c -> stored((GunDef.Feed.Cell) def.feed(), c.stack())).orElse(0L);
    }

    @Nullable
    private static FluidStack fluid(GunDef.Feed.Fluid feed, ItemStack s) {
        FluidSource src = fluidSource(s);
        FluidStack c = src == null ? null : src.contents(s);
        if (c == null || c.isEmpty()) {
            return c;
        }
        ResourceLocation tag = feed.fluids();
        return tag == null || c.is(TagKey.create(Registries.FLUID, tag)) ? c : null;
    }

    @Nullable
    private static EnergySource energySource(ItemStack s) {
        for (EnergySource e : ENERGY.values()) {
            if (e.stored(s) >= 0) {
                return e;
            }
        }
        return null;
    }

    @Nullable
    private static FluidSource fluidSource(ItemStack s) {
        for (FluidSource f : FLUID.values()) {
            if (f.contents(s) != null) {
                return f;
            }
        }
        return null;
    }
}
