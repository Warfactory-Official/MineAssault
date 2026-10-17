package com.wf.mineassault.gun;

import com.wf.wflib.magazine.MagFill;
import com.wf.wflib.magazine.MagContents;
import com.wf.wflib.magazine.Run;

import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GrenadeItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.round.Round;
import com.wf.wflib.ammo.CartridgeItem;
import net.minecraft.resources.ResourceLocation;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.OptionalDouble;

/** Carried mass, kg per item, from def masses. */
public final class Weights {
    private Weights() {
    }

    /** Empty => not a MineAssault item. */
    public static OptionalDouble unit(ItemStack s) {
        return switch (s.getItem()) {
            case GunItem g -> OptionalDouble.of(gun(g.def(), Guns.state(s)));
            case MagazineItem m -> OptionalDouble.of(magazine(m.def(), MagFill.contents(s)));
            case CartridgeItem c -> OptionalDouble.of(c.calibre().massKg());
            case AttachmentItem a -> OptionalDouble.of(a.def().massKg());
            case GrenadeItem g -> OptionalDouble.of(g.def().weightKg());
            default -> OptionalDouble.empty();
        };
    }

    public static double gun(GunDef def, GunState s) {
        double m = def.massKg() + runs(s.internal()) + s.chamber().map(Weights::round).orElse(0.0);
        for (Holder<Item> a : s.fitted()) {
            m += ((AttachmentItem) a.value()).def().massKg();
        }
        if (s.mag().isPresent()) {
            m += magazine(s.mag().get().def(), s.mag().get().contents());
        }
        return m;
    }

    /** Belt: {@code massKg} per link of {@code perLink} rounds, carried per loaded round (spent links fall off). */
    public static double magazine(MagazineDef def, MagContents c) {
        return def.feed() == MagazineDef.Feed.BELT ? c.total() * (double) def.massKg() / def.perLink() + runs(c)
                : def.massKg() + runs(c);
    }

    private static double runs(MagContents c) {
        double m = 0;
        for (Run r : c.runs()) {
            m += r.count() * round(r.round());
        }
        return m;
    }

    private static double round(ResourceLocation id) {
        return Round.of(id).massKg();
    }
}
