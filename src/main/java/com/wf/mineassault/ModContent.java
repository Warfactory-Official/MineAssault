package com.wf.mineassault;

import com.wf.wflib.barrel.BarrelState;
import com.wf.wflib.barrel.BarrelTypes;
import com.wf.wflib.barrel.Barrels;
import com.wf.wflib.magazine.MagazineItems;

import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.wflib.magazine.MagContents;
import com.wf.mineassault.gun.ModComponents;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GrenadeItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.item.PackArmorItem;
import com.wf.mineassault.item.PackBackpackItem;
import com.wf.mineassault.item.PackItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.Ammo;
import com.wf.wflib.ammo.AmmoItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Items, creative tabs (+ added rounds as WFLib cartridges). RegisterEvent: single-threaded, both sides. */
public final class ModContent {
    private static final Map<ResourceLocation, Item> ITEMS = new LinkedHashMap<>();
    public static final DeferredRegister<ArmorMaterial> MATERIALS =
            DeferredRegister.create(Registries.ARMOR_MATERIAL, MineAssault.MOD_ID);
    /** Every pack armour piece: GemRender-drawn, protection from WFLib; vanilla numbers unread while WFLib armour is on. */
    static final DeferredHolder<ArmorMaterial, ArmorMaterial> PACK_ARMOR = MATERIALS.register("pack_armor",
            () -> new ArmorMaterial(Map.of(ArmorItem.Type.HELMET, 0, ArmorItem.Type.CHESTPLATE, 0,
                    ArmorItem.Type.LEGGINGS, 0, ArmorItem.Type.BOOTS, 0, ArmorItem.Type.BODY, 0), 9,
                    SoundEvents.ARMOR_EQUIP_GENERIC, () -> Ingredient.EMPTY,
                    List.of(new ArmorMaterial.Layer(ResourceLocation.fromNamespaceAndPath(MineAssault.MOD_ID,
                            "pack_armor"))), 0, 0));

    private ModContent() {
    }

    /** Def id -> item; filled at item registration. */
    public static Map<ResourceLocation, Item> items() {
        return Collections.unmodifiableMap(ITEMS);
    }

    static void register(RegisterEvent event, Content content) {
        if (event.getRegistryKey().equals(Registries.ITEM)) {
            event.register(Registries.ITEM, helper -> {
                content.magazines().values().forEach(d -> put(helper, d.id(), new MagazineItem(d)));
                content.attachments().values().forEach(d -> put(helper, d.id(), new AttachmentItem(d)));
                content.guns().values().forEach(d -> put(helper, d.id(), new GunItem(d)));
                content.grenades().values().forEach(d -> put(helper, d.id(), new GrenadeItem(d)));
                content.armor().values().forEach(d -> put(helper, d.id(), new PackArmorItem(d, PACK_ARMOR)));
                content.backpacks().values().forEach(d -> put(helper, d.id(), new PackBackpackItem(d)));
            });
            barrelTypes(content);
        } else if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
            event.register(Registries.CREATIVE_MODE_TAB, helper -> {
                tabs(content).forEach((id, tab) -> {
                    List<Item> items = tab.items().stream().map(ITEMS::get).toList();
                    List<ResourceLocation> rounds = tab.rounds();
                    helper.register(tabId(id), CreativeModeTab.builder()
                            .title(Component.literal(tab.title()))
                            .icon(() -> icon(content, tab))
                            .displayItems((params, out) -> {
                                items.forEach(out::accept);
                                spares(content, tab.items()).forEach(out::accept);
                                rounds.forEach(r -> out.accept(AmmoItems.stack(r, 1)));
                            })
                            .build());
                });
            });
        }
    }

    public static final String MAGAZINES = "magazines", MAGAZINES_UNUSED = "magazines_unused";

    public record Tab(String title, List<ResourceLocation> items, List<ResourceLocation> rounds) {
    }

    /**
     * Tab id -> entries. Pack with {@code tab} => shared tab {@code slug(tab)}, else own tab {@code pack.id}.
     * Magazines of packs with {@code tab} leave those tabs: accepted by a gun => {@link #MAGAZINES}, else
     * {@link #MAGAZINES_UNUSED}.
     */
    public static Map<String, Tab> tabs(Content content) {
        Set<ResourceLocation> accepted = new HashSet<>();
        content.guns().values().forEach(g -> accepted.addAll(g.magazines()));
        Map<String, List<ResourceLocation>> items = new LinkedHashMap<>(), rounds = new LinkedHashMap<>();
        Map<String, String> titles = new LinkedHashMap<>();
        List<ResourceLocation> used = new ArrayList<>(), unused = new ArrayList<>();
        for (ContentPack p : content.packs()) {
            String id = p.tab().isEmpty() ? p.id() : p.tab().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
            for (ResourceLocation d : p.defs()) {
                if (content.magazines().containsKey(d) && !p.tab().isEmpty()) {
                    (accepted.contains(d) ? used : unused).add(d);
                } else if (content.guns().containsKey(d) || content.magazines().containsKey(d)
                        || content.attachments().containsKey(d) || content.grenades().containsKey(d)
                        || content.armor().containsKey(d) || content.backpacks().containsKey(d)) {
                    items.computeIfAbsent(id, k -> new ArrayList<>()).add(d);
                } else if (content.rounds().containsKey(d) && content.rounds().get(d).adds()) {
                    rounds.computeIfAbsent(id, k -> new ArrayList<>()).add(d);
                } else {
                    continue;
                }
                titles.putIfAbsent(id, p.tab().isEmpty() ? p.description() : p.tab());
            }
        }
        Map<String, Tab> out = new LinkedHashMap<>();
        titles.forEach((id, title) -> out.put(id, new Tab(title, items.getOrDefault(id, List.of()),
                rounds.getOrDefault(id, List.of()))));
        if (!used.isEmpty()) {
            out.put(MAGAZINES, new Tab("[MA] Magazines", used, List.of()));
        }
        if (!unused.isEmpty()) {
            out.put(MAGAZINES_UNUSED, new Tab("[MA] Magazines (unused)", unused, List.of()));
        }
        return out;
    }

    /** {@code GUN_STATE} default component. */
    public static GunState initial(Content content, GunDef gun) {
        return GunLogic.initial(gun, ITEMS::get, content.attachments()::get, c -> Ammo.defaultVariant(c).id());
    }

    /** Content reload: every item to its def in {@code content}. */
    static void rebind(Content content) {
        ITEMS.values().forEach(i -> ((PackItem) i).rebind(content));
        barrelTypes(content);
    }

    /** Quick-change gun barrels -> WFLib types, named after the gun. */
    private static void barrelTypes(Content content) {
        content.guns().values().forEach(g -> g.barrel().type().ifPresent(t ->
                BarrelTypes.register(t, ITEMS.get(g.id()).getDescription(), g.barrel())));
    }

    /** One new spare per quick-change type among {@code ids}' guns. */
    public static List<ItemStack> spares(Content content, List<ResourceLocation> ids) {
        if (!Barrels.live()) {
            return List.of();
        }
        return ids.stream().map(content.guns()::get).filter(java.util.Objects::nonNull)
                .flatMap(g -> g.barrel().type().stream()).distinct()
                .map(t -> Barrels.spare(t, BarrelState.NEW)).toList();
    }

    static void onModifyDefaultComponents(ModifyDefaultComponentsEvent event) {
        ITEMS.values().forEach(i -> {
            switch (i) {
                case GunItem g -> event.modify(g,
                        b -> b.set(ModComponents.GUN_STATE.get(), initial(MineAssault.content(), g.def())));
                case MagazineItem m -> event.modify(m, b -> b.set(MagazineItems.CONTENTS.get(), MagContents.EMPTY));
                default -> {
                }
            }
        });
    }

    /** First gun, else first item, else first round. */
    private static ItemStack icon(Content content, Tab tab) {
        return tab.items().stream().filter(content.guns()::containsKey).findFirst().or(() -> tab.items().stream().findFirst())
                .map(id -> new ItemStack(ITEMS.get(id)))
                .orElseGet(() -> AmmoItems.stack(tab.rounds().getFirst(), 1));
    }

    public static ResourceLocation tabId(String id) {
        return ResourceLocation.fromNamespaceAndPath(MineAssault.MOD_ID, id);
    }

    private static void put(RegisterEvent.RegisterHelper<Item> helper, ResourceLocation id, Item item) {
        helper.register(id, item);
        ITEMS.put(id, item);
    }
}
