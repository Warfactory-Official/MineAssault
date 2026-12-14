package com.wf.mineassault.gun.debug;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.logging.LogUtils;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.magazine.api.MagFill;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import com.wf.wflib.platform.ids.Ids;
import com.wf.wflib.platform.nbt.Nbt;

/**
 * {@code verify next|prev|goto <gun>|reset}: inventory (main + offhand; armour stays) -> one gun, empty, default
 * attachments + {@link #MAGS} full of its first magazine + one of each other accepted ({@link #OTHER_MAGS} max) (internal
 * feed: {@link #MAGS} loads loose) + spare barrel. Order = creative tabs (pack, def). Position = gun id in player data:
 * survives restarts; added / removed guns don't shift it. Off unless {@code -D}{@value #PROPERTY}{@code =true}.
 */
public final class GunVerify {
    public static final String PROPERTY = "mineassault.verify";
    public static final boolean ENABLED = Boolean.getBoolean(PROPERTY);
    private static final Logger LOGGER = LogUtils.getLogger();
    static final String KEY = MineAssault.MOD_ID + ":verify";
    static final int MAGS = 3, OTHER_MAGS = 8;
    private static final DynamicCommandExceptionType NOT_A_GUN =
            new DynamicCommandExceptionType(id -> Component.literal("not a gun: " + id));

    private GunVerify() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("verify")
                .then(ArmorVerify.node())
                .then(Commands.literal("next").executes(c -> step(c.getSource().getPlayerOrException(), 1)))
                .then(Commands.literal("prev").executes(c -> step(c.getSource().getPlayerOrException(), -1)))
                .then(Commands.literal("reset").executes(c -> {
                    c.getSource().getPlayerOrException().getPersistentData().remove(KEY);
                    c.getSource().sendSuccess(() -> Component.literal("verify: position cleared"), false);
                    return 1;
                }))
                .then(Commands.literal("goto").then(Commands.argument("gun", ResourceLocationArgument.id())
                        .suggests((c, b) -> SharedSuggestionProvider.suggestResource(order(), b))
                        .executes(c -> jump(c.getSource().getPlayerOrException(),
                                ResourceLocationArgument.getId(c, "gun")))));
    }

    static List<ResourceLocation> order() {
        List<ResourceLocation> out = new ArrayList<>();
        for (ContentPack p : MineAssault.content().packs()) {
            p.defs().stream().filter(MineAssault.content().guns()::containsKey).forEach(out::add);
        }
        return out;
    }

    private static int step(ServerPlayer p, int dir) {
        List<ResourceLocation> guns = order();
        int i = guns.indexOf(Ids.tryParse(Nbt.getString(p.getPersistentData(), KEY)));
        int next = i < 0 ? (dir > 0 ? 0 : guns.size() - 1) : Math.floorMod(i + dir, guns.size());
        return give(p, guns, next);
    }

    private static int jump(ServerPlayer p, ResourceLocation id) throws CommandSyntaxException {
        List<ResourceLocation> guns = order();
        int i = guns.indexOf(id);
        if (i < 0) {
            throw NOT_A_GUN.create(id);
        }
        return give(p, guns, i);
    }

    private static int give(ServerPlayer p, List<ResourceLocation> guns, int index) {
        ResourceLocation id = guns.get(index);
        GunDef def = MineAssault.content().guns().get(id);
        GunActions.cancel(p);
        Inventory inv = p.getInventory();
        inv.items.replaceAll(s -> ItemStack.EMPTY);
        inv.offhand.replaceAll(s -> ItemStack.EMPTY);
        inv.selected = 0;
        inv.items.set(0, new ItemStack(PackItems.items().get(id)));
        List<String> missing = new ArrayList<>();
        if (def.feed() instanceof GunDef.Feed.Internal f) {
            AmmoVariant round = Ammo.defaultVariant(f.calibres().getFirst());
            if (round == null) {
                missing.add(f.calibres().getFirst().toString());
            } else {
                MagFill.stacks(round.id(), f.capacity() * MAGS).forEach(inv::add);
            }
        } else {
            for (int m = 0; m < def.magazines().size() && m <= OTHER_MAGS; m++) {
                ResourceLocation magId = def.magazines().get(m);
                MagazineDef mag = MineAssault.content().magazines().get(magId);
                AmmoVariant round = Ammo.defaultVariant(mag.calibre());
                if (round == null) {
                    missing.add(mag.calibre().toString());
                    continue;
                }
                ItemStack full = MagFill.full(new ItemStack(PackItems.items().get(magId)), round.id());
                for (int n = m == 0 ? MAGS : 1; n > 0; n--) {
                    inv.add(full.copy());
                }
            }
        }
        PackItems.spares(MineAssault.content(), List.of(id)).forEach(inv::add);
        p.getPersistentData().putString(KEY, id.toString());
        p.displayClientMessage(line(index, guns.size(), id, def, missing), false);
        LOGGER.info("verify {}/{} {}", index + 1, guns.size(), id);
        return index + 1;
    }

    private static Component line(int index, int n, ResourceLocation id, GunDef def, List<String> missing) {
        Component name = Component.literal(id.toString()).withStyle(s -> s.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, id.toString()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("copy"))));
        Component out = Component.literal("[" + (index + 1) + "/" + n + "] ").append(name)
                .append(Component.literal(" " + feed(def)).withStyle(ChatFormatting.GRAY));
        return missing.isEmpty() ? out
                : Component.empty().append(out).append(Component.literal(" no round for " + String.join(", ", missing))
                        .withStyle(ChatFormatting.RED));
    }

    private static String feed(GunDef def) {
        return switch (def.feed()) {
            case GunDef.Feed.Internal f -> "internal " + f.capacity();
            case GunDef.Feed.Belt b -> "belt, " + def.magazines().size() + " boxes";
            case GunDef.Feed.Magazine m -> def.magazines().size() + " mags";
            case GunDef.Feed.Energy e -> "energy cell";
            case GunDef.Feed.Fluid f -> "fluid canister";
        };
    }
}
