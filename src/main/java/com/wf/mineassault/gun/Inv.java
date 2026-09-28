package com.wf.mineassault.gun;

import com.wf.mineassault.item.RoundItem;
import com.wf.mineassault.pack.def.RoundDef;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;

/** Player inventory access for loading; offhand searched first. */
public final class Inv {
    private Inv() {
    }

    private static ItemStack at(Inventory inv, int i) {
        return i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
    }

    @Nullable
    public static Holder<Item> firstRound(Inventory inv, Predicate<RoundDef> ok) {
        for (int i = -1; i < inv.items.size(); i++) {
            if (at(inv, i).getItem() instanceof RoundItem r && ok.test(r.def())) {
                return r.builtInRegistryHolder();
            }
        }
        return null;
    }

    public static int count(Inventory inv, Holder<Item> round) {
        int n = 0;
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack s = at(inv, i);
            if (s.is(round)) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** Removes up to {@code n}; returns removed. */
    public static int take(Inventory inv, Holder<Item> round, int n) {
        int left = n;
        for (int i = -1; i < inv.items.size() && left > 0; i++) {
            ItemStack s = at(inv, i);
            if (s.is(round)) {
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
        runs.forEach(r -> give(p, new ItemStack(r.round(), r.count())));
    }
}
