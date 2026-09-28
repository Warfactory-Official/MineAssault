package com.wf.mineassault.item;

import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import com.wf.mineassault.entity.DroppedGear;
import org.jetbrains.annotations.Nullable;

public final class GunItem extends Item implements PackItem {
    private final GunDef def;

    public GunItem(GunDef def) {
        super(new Item.Properties().stacksTo(1));
        this.def = def;
    }

    public GunDef def() {
        return def;
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public boolean hasCustomEntity(ItemStack stack) {
        return true;
    }

    @Nullable
    @Override
    public Entity createEntity(Level level, Entity location, ItemStack stack) {
        return DroppedGear.replace(level, location, stack);
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }
}
