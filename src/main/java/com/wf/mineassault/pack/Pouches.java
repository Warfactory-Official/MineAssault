package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.PouchDef;
import com.wf.wflib.backpack.api.BackpackSpec;
import com.wf.wflib.respiration.api.RespiratorFilter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Resolved {@link PouchDef}s -> WFLib pouches. */
public final class Pouches {
    private Pouches() {
    }

    public static List<BackpackSpec.Pouch> of(List<PouchDef> defs) {
        return of(defs, 0);
    }

    /** {@code filters} > 0 => leading pouch of any {@link RespiratorFilter}. */
    public static List<BackpackSpec.Pouch> of(List<PouchDef> defs, int filters) {
        List<BackpackSpec.Pouch> out = new ArrayList<>(defs.size() + 1);
        if (filters > 0) {
            out.add(new BackpackSpec.Pouch(filters, s -> s.getItem() instanceof RespiratorFilter, false,
                    Component.translatable("mineassault.pouch.filter")));
        }
        defs.forEach(d -> out.add(of(d)));
        return List.copyOf(out);
    }

    private static BackpackSpec.Pouch of(PouchDef p) {
        Set<Item> items = p.items().stream().filter(BuiltInRegistries.ITEM::containsKey)
                .map(BuiltInRegistries.ITEM::get).collect(Collectors.toUnmodifiableSet());
        List<TagKey<Item>> tags = p.itemTags().stream().map(t -> TagKey.create(Registries.ITEM, t)).toList();
        return new BackpackSpec.Pouch(p.count(), s -> items.contains(s.getItem()) || anyTag(s, tags), p.armor(),
                p.name() != null ? Component.translatable(p.name()) : Component.literal(String.join(", ", p.accepts())));
    }

    private static boolean anyTag(ItemStack stack, List<TagKey<Item>> tags) {
        for (TagKey<Item> t : tags) {
            if (stack.is(t)) {
                return true;
            }
        }
        return false;
    }
}
