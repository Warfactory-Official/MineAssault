package com.wf.mineassault.gun;

import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.wflib.magazine.api.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

public final class PackMagazineItem extends Item implements PackItem, Magazine {
    private volatile MagazineDef def;

    public PackMagazineItem(MagazineDef def) {
        super(new Item.Properties().stacksTo(1));
        this.def = def;
    }

    public MagazineDef def() {
        return def;
    }

    @Override
    public Display display() {
        return def().display();
    }

    @Override
    public ResourceLocation calibre() {
        return def.calibre();
    }

    @Override
    public int perLink() {
        return def.perLink();
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.magazines().get(def.id());
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        return CompatibilityTooltip.rows(def).map(r -> r);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.magazine(def, tooltip, flag);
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

    private float fill(ItemStack stack) {
        MagContents c = MagFill.contents(stack);
        return (float) c.total() / c.capacity(def.perLink());
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return fill(stack) < 1;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13 * fill(stack));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return Mth.hsvToRgb(fill(stack) / 3, 1, 1);
    }
}
