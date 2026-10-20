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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Items, one creative tab per pack with defs (+ its rounds as WFLib cartridges). RegisterEvent: single-threaded, both sides. */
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
                tabs(content).forEach((p, tab) -> {
                    List<Item> items = tab.items().stream().map(ITEMS::get).toList();
                    List<ResourceLocation> rounds = tab.rounds();
                    helper.register(tabId(p), CreativeModeTab.builder()
                            .title(Component.literal(tab.title()))
                            .icon(() -> icon(content, p, items, rounds))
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

    /** Pack with items or added rounds -> its creative tab's entries. */
    public record Tab(String title, List<ResourceLocation> items, List<ResourceLocation> rounds) {
    }

    public static Map<ContentPack, Tab> tabs(Content content) {
        Map<ContentPack, Tab> out = new LinkedHashMap<>();
        for (ContentPack p : content.packs()) {
            List<ResourceLocation> items = p.defs().stream().filter(d -> content.guns().containsKey(d)
                    || content.magazines().containsKey(d) || content.attachments().containsKey(d)
                    || content.grenades().containsKey(d) || content.armor().containsKey(d)
                    || content.backpacks().containsKey(d)).toList();
            List<ResourceLocation> rounds = p.defs().stream()
                    .filter(d -> content.rounds().containsKey(d) && content.rounds().get(d).adds()).toList();
            if (!items.isEmpty() || !rounds.isEmpty()) {
                out.put(p, new Tab(p.description(), items, rounds));
            }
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
    private static List<ItemStack> spares(Content content, List<ResourceLocation> ids) {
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
    private static ItemStack icon(Content content, ContentPack p, List<Item> items, List<ResourceLocation> rounds) {
        return p.defs().stream().filter(content.guns()::containsKey).findFirst().map(ITEMS::get)
                .map(ItemStack::new)
                .orElseGet(() -> items.isEmpty() ? AmmoItems.stack(rounds.getFirst(), 1) : new ItemStack(items.getFirst()));
    }

    public static ResourceLocation tabId(ContentPack p) {
        return ResourceLocation.fromNamespaceAndPath(MineAssault.MOD_ID, p.id());
    }

    private static void put(RegisterEvent.RegisterHelper<Item> helper, ResourceLocation id, Item item) {
        helper.register(id, item);
        ITEMS.put(id, item);
    }
}
