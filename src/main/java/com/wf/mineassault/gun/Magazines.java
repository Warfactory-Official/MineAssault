package com.wf.mineassault.gun;

import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.item.RoundItem;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Loose rounds <-> magazine item, from / to the player's inventory. */
public final class Magazines {
    private Magazines() {
    }

    /** Loads on top from the inventory following {@code preset}; stops at the first missing kind. Returns loaded. */
    public static int fill(Player p, ItemStack mag, LoadPreset preset) {
        MagazineDef def = ((MagazineItem) mag.getItem()).def();
        requireCalibre(def, preset.primary());
        if (preset.mix() != null) {
            requireCalibre(def, preset.mix().round());
        }
        MagContents c = Guns.contents(mag);
        Inventory inv = p.getInventory();
        Map<Holder<Item>, Integer> avail = new HashMap<>();
        int free = c.free(def.capacity());
        int n = 0;
        while (n < free) {
            Holder<Item> k = preset.roundAt(c.total() + n + 1);
            int a = avail.computeIfAbsent(k, h -> Inv.count(inv, h));
            if (a == 0) {
                break;
            }
            avail.put(k, a - 1);
            n++;
        }
        if (n == 0) {
            return 0;
        }
        MagContents loaded = c.load(preset, n, def.capacity());
        avail.forEach((k, left) -> Inv.take(inv, k, Inv.count(inv, k) - left));
        mag.set(ModComponents.MAG_CONTENTS.get(), loaded);
        return n;
    }

    /**
     * {@code FillMag}: main-hand magazine by {@code preset}; -1 => refused (no magazine, a kind that is not a round of
     * its calibre, mix count < 1). Else loaded.
     */
    public static int fillRequested(Player p, LoadPreset preset) {
        ItemStack mag = p.getMainHandItem();
        if (!(mag.getItem() instanceof MagazineItem m) || !fits(m.def(), preset.primary())
                || preset.mix() != null && !fits(m.def(), preset.mix().round())) {
            return -1;
        }
        return fill(p, mag, preset);
    }

    private static boolean fits(MagazineDef def, Holder<Item> round) {
        return round.value() instanceof RoundItem r && GunLogic.acceptsRound(def, r.def());
    }

    /** Single kind: the first calibre match in the inventory. */
    public static int fill(Player p, ItemStack mag) {
        MagazineDef def = ((MagazineItem) mag.getItem()).def();
        Holder<Item> r = Inv.firstRound(p.getInventory(), d -> GunLogic.acceptsRound(def, d));
        return r == null ? 0 : fill(p, mag, LoadPreset.of(r));
    }

    /** All rounds back to the inventory; links kept. Returns unloaded. */
    public static int unload(Player p, ItemStack mag) {
        MagContents c = Guns.contents(mag);
        int n = c.total();
        Inv.giveRuns(p, c.runs());
        mag.set(ModComponents.MAG_CONTENTS.get(), new MagContents(List.of(), c.links()));
        return n;
    }

    /** Seated mag leaving a gun: belts split into single links, box mags whole. */
    public static List<ItemStack> ejected(@Nullable MagRef m) {
        if (m == null) {
            return List.of();
        }
        MagazineDef def = m.def();
        if (def.feed() == MagazineDef.Feed.BELT) {
            return m.contents().split(def.capacity()).stream().map(c -> m.with(c).toStack()).toList();
        }
        return List.of(m.toStack());
    }

    private static void requireCalibre(MagazineDef def, Holder<Item> round) {
        if (!(round.value() instanceof RoundItem r) || !GunLogic.acceptsRound(def, r.def())) {
            throw new IllegalArgumentException(round.getRegisteredName() + " does not fit " + def.id());
        }
    }
}
