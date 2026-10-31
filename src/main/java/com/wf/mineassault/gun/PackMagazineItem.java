package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.magazine.api.MagContents;
import com.wf.wflib.magazine.api.MagFill;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.magazine.api.PlayerRounds;
import com.wf.wflib.magazine.api.RoundStore;
import com.wf.mineassault.pack.def.MagazineDef;
import com.wf.mineassault.pack.Content;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import net.minecraft.world.level.Level;

import java.util.List;
import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.PackItem;

/** Use: load loose rounds; sneak-use: unload. */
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
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.magazine(def, tooltip, flag);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(stack);
        }
        RoundStore store = new PlayerRounds(player);
        int moved = player.isShiftKeyDown() ? MagFill.unload(store, stack) : MagFill.fill(store, stack);
        return moved > 0 ? InteractionResultHolder.consume(stack) : InteractionResultHolder.pass(stack);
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
