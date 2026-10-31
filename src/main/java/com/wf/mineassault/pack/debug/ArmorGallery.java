package com.wf.mineassault.pack.debug;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.wf.mineassault.pack.PackArmorItem;
import com.wf.mineassault.pack.ContentPack;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.PackItems;

/**
 * {@code armor gallery [pack]}: one named armour stand per armour set, facing -Z, rows of {@link #ROW} along +X from the
 * executor, packs stacked along +Z. Set = item path minus a slot suffix (converter: MW multi-slot defs).
 */
public final class ArmorGallery {
    static final Pattern SLOT_SUFFIX = Pattern.compile("_(head|chest|legs|feet|vest)$");
    static final int ROW = 25;
    static final double STEP_X = 1.5;
    static final double STEP_Z = 3;

    private ArmorGallery() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("armor").then(Commands.literal("gallery")
                .executes(c -> gallery(c.getSource(), null))
                .then(Commands.argument("pack", StringArgumentType.string())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                sets(null).keySet().stream().map(p -> StringArgumentType.escapeIfRequired(p.id())), b))
                        .executes(c -> gallery(c.getSource(), StringArgumentType.getString(c, "pack")))));
    }

    /** Pack -> set name -> pieces. */
    static Map<ContentPack, Map<String, List<PackArmorItem>>> sets(@Nullable String pack) {
        Map<ContentPack, Map<String, List<PackArmorItem>>> out = new LinkedHashMap<>();
        for (ContentPack p : MineAssault.content().packs()) {
            if (pack != null && !p.id().equals(pack)) {
                continue;
            }
            for (ResourceLocation id : p.defs()) {
                Item item = PackItems.items().get(id);
                if (item instanceof PackArmorItem a) {
                    out.computeIfAbsent(p, k -> new LinkedHashMap<>())
                            .computeIfAbsent(SLOT_SUFFIX.matcher(id.getPath()).replaceFirst(""), k -> new ArrayList<>())
                            .add(a);
                }
            }
        }
        return out;
    }

    private static int gallery(CommandSourceStack src, @Nullable String pack) {
        ServerLevel level = src.getLevel();
        Vec3 o = src.getPosition();
        int row = 0, stands = 0;
        for (Map<String, List<PackArmorItem>> sets : sets(pack).values()) {
            int col = 0;
            for (Map.Entry<String, List<PackArmorItem>> set : sets.entrySet()) {
                if (col == ROW) {
                    col = 0;
                    row++;
                }
                ArmorStand stand = new ArmorStand(level, o.x + col++ * STEP_X, o.y, o.z + (row + 1) * STEP_Z);
                stand.setYRot(180);
                stand.setYBodyRot(180);
                stand.setYHeadRot(180);
                for (PackArmorItem piece : set.getValue()) {
                    stand.setItemSlot(piece.getEquipmentSlot(), new ItemStack(piece));
                }
                String name = set.getKey();
                stand.setCustomName(Component.literal(name.substring(name.lastIndexOf('/') + 1)));
                stand.setCustomNameVisible(true);
                level.addFreshEntity(stand);
                stands++;
            }
            row += 2;
        }
        int n = stands;
        src.sendSuccess(() -> Component.literal(n + " armour stands"), true);
        return n;
    }
}
