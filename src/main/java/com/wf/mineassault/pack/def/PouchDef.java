package com.wf.mineassault.pack.def;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;

/**
 * {@code count} leading container slots taking {@code accepts}: item ids / {@code #tag} (pack tag, else item tag).
 * {@code items} + {@code itemTags}: {@code accepts} resolved by the loader (pack tags expanded); empty before.
 *
 * @param armor carrier only: contents are armour layers behind the carrier (plate pockets)
 * @param name  translation key; null => {@code accepts} listed
 */
public record PouchDef(int count, List<String> accepts, boolean armor, @Nullable String name,
                       Set<ResourceLocation> items, Set<ResourceLocation> itemTags) {

    public PouchDef resolved(Set<ResourceLocation> items, Set<ResourceLocation> itemTags) {
        return new PouchDef(count, accepts, armor, name, Set.copyOf(items), Set.copyOf(itemTags));
    }
}
