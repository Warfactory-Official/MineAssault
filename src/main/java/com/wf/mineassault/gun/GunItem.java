package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.mineassault.pack.Content;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.PackItem;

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
    public Display display() {
        return def().display();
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
        GunState s = stack.get(GunContent.GUN_STATE.get());
        if (s != null) {
            Barrels.tooltip(def.barrel(), s.barrel(), tooltip);
        }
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
