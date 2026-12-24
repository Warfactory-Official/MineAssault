package com.wf.mineassault.pack;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.*;

/** Names for the same pack and WFLib items that the loading and fitting rules accept. */
public final class CompatibilityTooltip {
    private CompatibilityTooltip() {
    }

    public static void magazine(MagazineDef def, List<Component> lines, TooltipFlag flag) {
        pack(def.id(), lines);
        if (!expanded(lines, flag) || !names()) {
            return;
        }
        ammo(List.of(def.calibre()), lines);
    }

    public static void gun(GunDef def, List<Component> lines, TooltipFlag flag) {
        pack(def.id(), lines);
        if (!expanded(lines, flag) || !names()) {
            return;
        }
        List<ItemStack> cells = cellItems(def);
        if (cells.isEmpty()) {
            ammo(calibres(def), lines);
        } else {
            heading(lines, "ammo");
            cells.forEach(cell -> entry(lines, cell.getHoverName()));
        }

        heading(lines, "magazines");
        if (def.magazines().isEmpty()) {
            none(lines, cells.isEmpty() ? "internal_feed" : "none");
        } else {
            def.magazines().forEach(id -> entry(lines, itemName(id)));
        }

        heading(lines, "attachments");
        Map<ResourceLocation, AttachmentOption> options = attachments(def);
        if (options.isEmpty()) {
            none(lines, "none");
        } else {
            options.forEach((id, option) -> {
                Component name = itemName(id);
                if (option.via() != null) {
                    name = Component.translatable("mineassault.tooltip.on_attachment", name,
                            itemName(option.via()));
                }
                entry(lines, Component.translatable("mineassault.tooltip.slot." + option.slot().key(), name));
            });
        }
    }

    /** Icon rows; the client component draws them only while Shift held and Ctrl not. */
    public static Optional<CompatibilityRows> rows(GunDef def) {
        List<CompatibilityRows.Row> rows = new ArrayList<>();
        List<ItemStack> cells = cellItems(def);
        rows.add(new CompatibilityRows.Row(Component.translatable("mineassault.tooltip.row.ammo"),
                cells.isEmpty() ? ammoIcons(calibres(def)) : cells, Component.translatable("mineassault.tooltip.none")));
        rows.add(new CompatibilityRows.Row(Component.translatable("mineassault.tooltip.row.magazines"),
                def.magazines().stream().map(CompatibilityTooltip::icon).filter(Objects::nonNull).toList(),
                Component.translatable(cells.isEmpty() ? "mineassault.tooltip.internal_feed" : "mineassault.tooltip.none")));
        Map<Slot, List<ItemStack>> bySlot = new TreeMap<>();
        attachments(def).forEach((id, option) -> {
            ItemStack icon = icon(id);
            if (icon != null) {
                bySlot.computeIfAbsent(option.slot(), k -> new ArrayList<>()).add(icon);
            }
        });
        bySlot.forEach((slot, icons) -> rows.add(new CompatibilityRows.Row(
                Component.translatableWithFallback("mineassault.tooltip.row." + slot.key(), slot.key()), icons,
                Component.translatable("mineassault.tooltip.none"))));
        return Optional.of(new CompatibilityRows(rows));
    }

    public static Optional<CompatibilityRows> rows(MagazineDef def) {
        return Optional.of(new CompatibilityRows(List.of(new CompatibilityRows.Row(
                Component.translatable("mineassault.tooltip.row.ammo"), ammoIcons(List.of(def.calibre())),
                Component.translatable("mineassault.tooltip.none")))));
    }

    private static boolean names() {
        return FMLEnvironment.dist.isClient() && CompatibilityRows.ctrlDown();
    }

    private static List<ResourceLocation> calibres(GunDef def) {
        Set<ResourceLocation> calibres = new LinkedHashSet<>();
        if (def.feed() instanceof GunDef.Feed.Internal in) {
            calibres.addAll(in.calibres());
        } else {
            for (ResourceLocation id : def.magazines()) {
                calibres.add(MineAssault.content().magazines().get(id).calibre());
            }
        }
        return List.copyOf(calibres);
    }

    /** Cell feed (energy / fluid): the items it is fed from, its tag expanded; empty for any other feed. */
    private static List<ItemStack> cellItems(GunDef def) {
        if (!(def.feed() instanceof GunDef.Feed.Cell c)) {
            return List.of();
        }
        GunDef.Accepts a = c.accepts();
        List<ItemStack> items = new ArrayList<>();
        if (a.tag() != null) {
            BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, a.tag()))
                    .forEach(h -> items.add(new ItemStack(h)));
        } else {
            a.ids().forEach(id -> BuiltInRegistries.ITEM.getOptional(id).ifPresent(i -> items.add(new ItemStack(i))));
        }
        return items;
    }

    private static List<ItemStack> ammoIcons(List<ResourceLocation> calibres) {
        List<ItemStack> icons = new ArrayList<>();
        for (ResourceLocation calibre : calibres) {
            for (AmmoVariant variant : Ammo.variantsOf(calibre)) {
                icons.add(AmmoItems.stack(variant, 1));
            }
        }
        return icons;
    }

    private static ItemStack icon(ResourceLocation id) {
        Item item = PackItems.items().get(id);
        return item == null ? null : new ItemStack(item);
    }

    public static void pack(ResourceLocation id, List<Component> lines) {
        for (ContentPack owner : MineAssault.content().packs()) {
            if (owner.defs().contains(id)) {
                lines.add(Component.literal(owner.description()).withStyle(ChatFormatting.DARK_GRAY));
                return;
            }
        }
    }

    private static boolean expanded(List<Component> lines, TooltipFlag flag) {
        if (flag.hasShiftDown()) {
            return true;
        }
        lines.add(Component.translatable("mineassault.tooltip.shift")
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        return false;
    }

    private static void ammo(List<ResourceLocation> calibres, List<Component> lines) {
        heading(lines, "ammo");
        boolean found = false;
        for (ResourceLocation calibre : calibres) {
            for (AmmoVariant variant : Ammo.variantsOf(calibre)) {
                entry(lines, AmmoItems.stack(variant, 1).getHoverName());
                found = true;
            }
        }
        if (!found) {
            none(lines, "none");
        }
    }

    private static void heading(List<Component> lines, String key) {
        lines.add(Component.translatable("mineassault.tooltip." + key).withStyle(ChatFormatting.GOLD));
    }

    private static void none(List<Component> lines, String key) {
        entry(lines, Component.translatable("mineassault.tooltip." + key));
    }

    private static void entry(List<Component> lines, Component name) {
        lines.add(Component.literal("  • ").withStyle(ChatFormatting.GRAY).append(name));
    }

    private static Component itemName(ResourceLocation id) {
        Item item = PackItems.items().get(id);
        return item == null ? Component.literal(id.toString()) : new ItemStack(item).getHoverName();
    }

    private record AttachmentOption(Slot slot, ResourceLocation via) {
    }

    /** Direct slots first, then slots contributed by each reachable attachment. */
    private static Map<ResourceLocation, AttachmentOption> attachments(GunDef def) {
        Map<ResourceLocation, AttachmentOption> result = new LinkedHashMap<>();
        addSlots(def.slots(), null, result);
        for (ResourceLocation id : new ArrayList<>(result.keySet())) {
            addChildren(id, result);
        }
        return result;
    }

    private static void addChildren(ResourceLocation parent, Map<ResourceLocation, AttachmentOption> result) {
        AttachmentDef def = MineAssault.content().attachments().get(parent);
        if (def == null) {
            return;
        }
        List<ResourceLocation> added = addSlots(def.slots(), parent, result);
        added.forEach(id -> addChildren(id, result));
    }

    private static List<ResourceLocation> addSlots(Map<Slot, GunDef.SlotDef> slots, ResourceLocation parent,
                                                    Map<ResourceLocation, AttachmentOption> result) {
        List<ResourceLocation> added = new ArrayList<>();
        for (GunDef.SlotDef def : slots.values()) {
            for (ResourceLocation id : def.accepts()) {
                AttachmentDef a = MineAssault.content().attachments().get(id);
                if (a != null && result.putIfAbsent(id, new AttachmentOption(a.slot(), parent)) == null) {
                    added.add(id);
                }
            }
        }
        return added;
    }
}
