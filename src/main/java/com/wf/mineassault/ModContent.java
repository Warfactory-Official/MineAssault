package com.wf.mineassault;

import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.gun.ModComponents;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.item.MagazineItem;
import com.wf.mineassault.item.RoundItem;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackException;
import com.wf.mineassault.pack.def.RoundDef;
import com.wf.mineassault.round.RoundPresets;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.kinetic.KineticPresetRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Items, WFLib presets, one creative tab per pack with defs. RegisterEvent: single-threaded, both sides. */
public final class ModContent {
    private static final Map<ResourceLocation, Item> ITEMS = new LinkedHashMap<>();

    private ModContent() {
    }

    /** Def id -> item; filled at item registration. */
    public static Map<ResourceLocation, Item> items() {
        return Collections.unmodifiableMap(ITEMS);
    }

    /** Effects of other mods bind here (registered after pack parse); refusal => {@link PackException}. */
    private static KineticPreset preset(Content content, RoundDef d) {
        try {
            return RoundPresets.preset(d);
        } catch (IllegalArgumentException e) {
            String pack = content.packs().stream().filter(p -> p.defs().contains(d.id())).map(ContentPack::id)
                    .findFirst().orElseThrow();
            throw new PackException(List.of(pack + ": mineassault/" + d.id().getNamespace() + "/rounds/"
                    + d.id().getPath() + ".json: effects: " + e.getMessage()));
        }
    }

    static void register(RegisterEvent event, Content content) {
        if (event.getRegistryKey().equals(Registries.ITEM)) {
            event.register(Registries.ITEM, helper -> {
                content.rounds().values().forEach(d -> {
                    KineticPresetRegistry.register(preset(content, d));
                    put(helper, d.id(), new RoundItem(d));
                });
                content.magazines().values().forEach(d -> put(helper, d.id(), new MagazineItem(d)));
                content.attachments().values().forEach(d -> put(helper, d.id(), new AttachmentItem(d)));
                content.guns().values().forEach(d -> put(helper, d.id(), new GunItem(d)));
            });
        } else if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
            event.register(Registries.CREATIVE_MODE_TAB, helper -> {
                for (ContentPack p : content.packs()) {
                    List<Item> items = p.defs().stream().map(ITEMS::get).toList();
                    if (items.isEmpty()) {
                        continue;
                    }
                    Item icon = p.defs().stream().filter(content.guns()::containsKey).findFirst().map(ITEMS::get)
                            .orElse(items.getFirst());
                    helper.register(tabId(p), CreativeModeTab.builder()
                            .title(Component.translatableWithFallback("itemGroup." + MineAssault.MOD_ID + "." + p.id(),
                                    p.description()))
                            .icon(() -> new ItemStack(icon))
                            .displayItems((params, out) -> items.forEach(out::accept))
                            .build());
                }
            });
        }
    }

    static void onModifyDefaultComponents(ModifyDefaultComponentsEvent event) {
        ITEMS.values().forEach(i -> {
            switch (i) {
                case GunItem g -> event.modify(g,
                        b -> b.set(ModComponents.GUN_STATE.get(), GunLogic.initial(g.def(), ITEMS::get)));
                case MagazineItem m -> event.modify(m, b -> b.set(ModComponents.MAG_CONTENTS.get(), MagContents.EMPTY));
                default -> {
                }
            }
        });
    }

    public static ResourceLocation tabId(ContentPack p) {
        return ResourceLocation.fromNamespaceAndPath(MineAssault.MOD_ID, p.id());
    }

    private static void put(RegisterEvent.RegisterHelper<Item> helper, ResourceLocation id, Item item) {
        helper.register(id, item);
        ITEMS.put(id, item);
    }
}
