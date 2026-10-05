package com.wf.mineassault.item;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.Content;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import com.wf.mineassault.entity.DroppedGear;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class GunItem extends Item implements PackItem {
    private volatile GunDef def;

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
    public void rebind(Content content) {
        def = content.guns().get(def.id());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.gun(def, tooltip, flag);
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
