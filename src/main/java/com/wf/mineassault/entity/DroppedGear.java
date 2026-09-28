package com.wf.mineassault.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Dropped gun / magazine: an item entity drawn lying flat ({@code DroppedGearRenderer}); vanilla item physics. */
public final class DroppedGear extends ItemEntity {
    public DroppedGear(EntityType<? extends DroppedGear> type, Level level) {
        super(type, level);
    }

    /** Server side: replaces the vanilla item entity {@code original} (state copied: pickup delay, owner, age). */
    @Nullable
    public static Entity replace(Level level, Entity original, ItemStack stack) {
        if (level.isClientSide || !(original instanceof ItemEntity item)) {
            return null;
        }
        DroppedGear g = new DroppedGear(ModEntities.DROPPED_GEAR.get(), level);
        g.load(item.saveWithoutId(new CompoundTag()));
        g.setItem(stack);
        return g;
    }
}
