package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.PouchDef;
import com.wf.wflib.backpack.api.BackpackSpec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Resolved {@link PouchDef}s -> WFLib pouches. */
public final class Pouches {
    private Pouches() {
    }

    public static List<BackpackSpec.Pouch> of(List<PouchDef> defs) {
        return defs.stream().map(Pouches::of).toList();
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
