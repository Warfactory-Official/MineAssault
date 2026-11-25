package com.wf.mineassault.gun;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.wear.PartRole;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Part items: one per (family, non-barrel role) and per (barrel group, calibre, length class) barrel, id
 * {@code <family ns>:part/<family path>/<role>} / {@code mineassault:part/<barrel group>/barrel/<calibre path>_<length>}
 * ({@link com.wf.mineassault.pack.def.Maintenance#barrelGroup}: shared across families). {@code mineassault:dp}:
 * points left, absent => full; on part and suppressor stacks.
 */
public final class Parts {
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Float>> DP = GunContent.DP,
            DIRT = GunContent.DIRT;

    /** Barrel: {@code family} = {@code mineassault:<barrel group>}; {@code calibre} / {@code length}: barrel only. */
    public record Key(ResourceLocation family, PartRole role, @Nullable ResourceLocation calibre,
                      @Nullable String length) {
        public ResourceLocation id() {
            String base = "part/" + family.getPath() + "/" + role.key();
            return family.withPath(calibre == null ? base : base + "/" + calibre.getPath() + "_" + length);
        }
    }

    /** {@code name}: family def name, else the first member's item name; {@code members}: guns it fits. */
    public record Entry(Key key, float dp, @Nullable String name, List<ResourceLocation> members) {
    }

    private static final Map<ResourceLocation, PartItem> ITEMS = new LinkedHashMap<>();

    private Parts() {
    }

    public static Map<ResourceLocation, PartItem> items() {
        return Collections.unmodifiableMap(ITEMS);
    }

    /** Fitted part key of {@code gun}'s {@code role}; null => role absent or barrel without calibre. */
    @Nullable
    public static Key key(GunDef gun, PartRole role) {
        Maintenance m = gun.maintenance();
        if (!m.has(role)) {
            return null;
        }
        if (role != PartRole.BARREL) {
            return new Key(m.family(), role, null, null);
        }
        return m.calibre() == null ? null : new Key(MineAssault.id(m.barrelGroup()), role, m.calibre(), m.length());
    }

    /** Item id -> entry, gun order. */
    public static Map<ResourceLocation, Entry> catalog(Content c) {
        Map<ResourceLocation, Entry> out = new LinkedHashMap<>();
        for (GunDef g : c.guns().values()) {
            for (PartRole r : g.maintenance().roles()) {
                Key k = key(g, r);
                if (k == null) {
                    continue;
                }
                Entry prev = out.get(k.id());
                List<ResourceLocation> members = new ArrayList<>(prev == null ? List.of() : prev.members());
                members.add(g.id());
                out.put(k.id(), new Entry(k, g.maintenance().parts().get(r).dp(),
                        prev != null ? prev.name() : g.maintenance().familyName(), List.copyOf(members)));
            }
        }
        return out;
    }

    private static Cleaning.Kit kit;

    /** The cleaning kit item; null before registration. */
    public static Cleaning.Kit kit() {
        return kit;
    }

    public static void register(RegisterEvent.RegisterHelper<Item> helper, Content c) {
        helper.register(MineAssault.id("cleaning_kit"), kit = new Cleaning.Kit());
        catalog(c).forEach((id, e) -> {
            PartItem item = new PartItem(e);
            helper.register(id, item);
            ITEMS.put(id, item);
        });
    }

    /** Content reload: same id set ({@code ContentReload}). */
    public static void rebind(Content c) {
        catalog(c).forEach((id, e) -> ITEMS.get(id).rebind(e));
    }

    /** Barrel group display name, else the first member's family name. */
    public static Component barrelGroupName(Entry e) {
        return Component.translatableWithFallback("mineassault.part.barrel_group." + e.key().family().getPath(),
                familyName(e).getString());
    }

    /** Family display name: def {@code name}, else the first member gun's item name. */
    public static Component familyName(Entry e) {
        if (e.name() != null) {
            return Component.literal(e.name());
        }
        Item gun = PackItems.items().get(e.members().getFirst());
        return gun == null ? Component.literal(e.key().family().toString()) : gun.getDescription();
    }

    /** dp left on a part / suppressor stack. */
    public static float dp(ItemStack stack, float max) {
        Float d = stack.get(DP.get());
        return d == null ? max : Math.min(d, max);
    }

    /** Fouling on a part / suppressor stack. */
    public static float dirt(ItemStack stack) {
        Float d = stack.get(GunContent.DIRT.get());
        return d == null ? 0 : d;
    }

    /** One new part per catalog id, catalog order. */
    public static List<ItemStack> stacks(Content c) {
        List<ItemStack> out = new ArrayList<>();
        out.add(new ItemStack(kit));
        catalog(c).keySet().forEach(id -> {
            if (ITEMS.containsKey(id)) {
                out.add(new ItemStack(ITEMS.get(id)));
            }
        });
        return out;
    }
}
