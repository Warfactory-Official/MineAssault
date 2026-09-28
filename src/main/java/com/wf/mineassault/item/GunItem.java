package com.wf.mineassault.item;

import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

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
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }
}
