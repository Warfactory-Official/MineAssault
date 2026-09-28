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
    /** Replaced vanilla entity, until the first tick: its spawner may still write it after the join. */
    @Nullable
    private ItemEntity source;

    public DroppedGear(EntityType<? extends DroppedGear> type, Level level) {
        super(type, level);
    }

    /** {@code /give} {@code makeFakeItem}s the entity it spawned (the replaced one) => this copy is display-only too. */
    @Override
    public void tick() {
        if (source != null) {
            if (source.getAge() == source.getItem().getEntityLifespan(level()) - 1) {
                makeFakeItem();
            }
            source = null;
        }
        super.tick();
    }

    /** {@code ItemPickupParticle} draws this copy through the type's renderer: must stay a {@link DroppedGear}. */
    @Override
    public ItemEntity copy() {
        DroppedGear g = new DroppedGear(ModEntities.DROPPED_GEAR.get(), level());
        g.setItem(getItem().copy());
        g.copyPosition(this);
        g.setUUID(getUUID());
        return g;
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
        g.source = item;
        return g;
    }
}
