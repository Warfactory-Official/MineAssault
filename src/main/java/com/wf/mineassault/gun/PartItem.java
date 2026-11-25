package com.wf.mineassault.gun;

import com.wf.mineassault.wear.PartRole;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** One {@link Parts.Entry}; dp on the stack ({@link Parts#DP}). */
public final class PartItem extends Item {
    private volatile Parts.Entry entry;

    PartItem(Parts.Entry entry) {
        super(new Item.Properties().stacksTo(1));
        this.entry = entry;
    }

    public Parts.Entry entry() {
        return entry;
    }

    void rebind(Parts.Entry e) {
        entry = e;
    }

    public float dp(ItemStack stack) {
        return Parts.dp(stack, entry.dp());
    }

    public float condition(ItemStack stack) {
        return Math.clamp(dp(stack) / entry.dp(), 0, 1);
    }

    @Override
    public Component getName(ItemStack stack) {
        Parts.Key k = entry.key();
        return k.role() == PartRole.BARREL
                ? Component.translatable("item.mineassault.part.barrel", Parts.barrelGroupName(entry),
                k.calibre().getPath(), Component.translatable("mineassault.part.length." + k.length()))
                : Component.translatable("item.mineassault.part." + k.role().key(), Parts.familyName(entry));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(conditionLine(condition(stack)));
        if (entry.key().role() != PartRole.BARREL) {
            tooltip.add(cleanLine(1 - Parts.dirt(stack)));
        }
        if (entry.key().role() == PartRole.BARREL) {
            tooltip.add(Component.translatable("tooltip.mineassault.part.workshop").withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    static Component cleanLine(float c) {
        int pct = Math.round(c * 100);
        return Component.translatable("tooltip.mineassault.part.clean", pct)
                .withStyle(c >= 0.5F ? ChatFormatting.GRAY : c >= 0.25F ? ChatFormatting.GOLD : ChatFormatting.RED);
    }

    static Component conditionLine(float c) {
        int pct = Math.round(c * 100);
        return Component.translatable("tooltip.mineassault.part.condition", pct)
                .withStyle(c >= 0.6F ? ChatFormatting.GRAY : c >= 0.3F ? ChatFormatting.GOLD : ChatFormatting.RED);
    }
}
