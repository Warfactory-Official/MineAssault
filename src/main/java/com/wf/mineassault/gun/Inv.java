package com.wf.mineassault.gun;

import com.wf.wflib.ammo.AmmoItems;
import com.wf.wflib.ammo.AmmoVariant;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;

/** Player inventory access for loading; offhand searched first. Rounds = WFLib cartridge stacks by variant. */
public final class Inv {
    private Inv() {
    }

    private static ItemStack at(Inventory inv, int i) {
        return i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
    }

    @Nullable
    private static ResourceLocation variant(ItemStack s) {
        AmmoVariant v = AmmoItems.variantOf(s);
        return v == null ? null : v.id();
    }

    @Nullable
    public static ResourceLocation firstRound(Inventory inv, Predicate<AmmoVariant> ok) {
        for (int i = -1; i < inv.items.size(); i++) {
            AmmoVariant v = AmmoItems.variantOf(at(inv, i));
            if (v != null && ok.test(v)) {
                return v.id();
            }
        }
        return null;
    }

    public static int count(Inventory inv, ResourceLocation round) {
        int n = 0;
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack s = at(inv, i);
            if (round.equals(variant(s))) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** Removes up to {@code n}; returns removed. */
    public static int take(Inventory inv, ResourceLocation round, int n) {
        int left = n;
        for (int i = -1; i < inv.items.size() && left > 0; i++) {
            ItemStack s = at(inv, i);
            if (round.equals(variant(s))) {
                int t = Math.min(left, s.getCount());
                s.shrink(t);
                left -= t;
            }
        }
        if (left != n) {
            inv.setChanged();
        }
        return n - left;
    }

    /** Inventory, else dropped. */
    public static void give(Player p, ItemStack s) {
        p.getInventory().placeItemBackInInventory(s);
    }

    public static void giveRuns(Player p, List<Run> runs) {
        runs.forEach(r -> giveRounds(p, r.round(), r.count()));
    }

    /** Split into max-size stacks. */
    public static void giveRounds(Player p, ResourceLocation round, int n) {
        while (n > 0) {
            ItemStack s = AmmoItems.stack(round, 1);
            int k = Math.min(n, s.getMaxStackSize());
            s.setCount(k);
            give(p, s);
            n -= k;
        }
    }
}
