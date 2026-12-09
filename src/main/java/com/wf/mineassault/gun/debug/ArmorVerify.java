package com.wf.mineassault.gun.debug;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.ContentPack;
import com.wf.mineassault.pack.PackItems;
import com.wf.mineassault.pack.def.ArmorDef;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import com.wf.wflib.backpack.api.WornGear;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

final class ArmorVerify {
    static final String TAG = MineAssault.MOD_ID + ".verify_armor";
    static final int PER_ROW = 32;
    static final double STEP_X = 1.5, STEP_Z = 3;

    private ArmorVerify() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("armor").executes(c -> spawn(c.getSource(), c.getSource().getPlayerOrException()));
    }

    private static int spawn(CommandSourceStack src, ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        List<Entity> old = new ArrayList<>();
        level.getAllEntities().forEach(e -> {
            if (e.getTags().contains(TAG)) {
                old.add(e);
            }
        });
        old.forEach(Entity::discard);
        double x0 = Math.floor(p.getX()) + 0.5, y = p.getY(), z0 = Math.floor(p.getZ()) + 2.5;
        int row = 0, n = 0;
        for (ContentPack pack : MineAssault.content().packs()) {
            List<ArmorDef> defs = pack.defs().stream().map(MineAssault.content().armor()::get)
                    .filter(d -> d != null).toList();
            for (int i = 0; i < defs.size(); i++) {
                if (i > 0 && i % PER_ROW == 0) {
                    row++;
                }
                ArmorDef d = defs.get(i);
                double x = x0 + (i % PER_ROW) * STEP_X, z = z0 + row * STEP_Z;
                level.getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z));
                ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
                stand.moveTo(x, y, z, 180, 0);
                stand.setNoGravity(true);
                stand.setShowArms(true);
                stand.addTag(TAG);
                stand.setCustomName(Component.literal(d.id().toString()));
                stand.setCustomNameVisible(true);
                ItemStack stack = new ItemStack(PackItems.items().get(d.id()));
                EquipmentSlot slot = d.slot().equipment;
                if (d.slot() == ArmorDef.ArmorSlot.CARRIER) {
                    stand.setData(WornGear.CARRIER.worn, stack);
                } else {
                    stand.setItemSlot(slot == null ? EquipmentSlot.MAINHAND : slot, stack);
                }
                level.addFreshEntity(stand);
                n++;
            }
            if (!defs.isEmpty()) {
                row++;
            }
        }
        int count = n, rows = row;
        src.sendSuccess(() -> Component.literal("verify armor: " + count + " stands, " + rows + " rows (removed "
                + old.size() + ")"), true);
        return count;
    }
}
