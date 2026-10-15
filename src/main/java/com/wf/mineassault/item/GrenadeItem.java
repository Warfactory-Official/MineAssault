package com.wf.mineassault.item;

import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.def.GrenadeDef;
import com.wf.wflib.api.ChargeItem;
import com.wf.wflib.api.ChargeSpec;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** Hand grenade; handling in {@code grenade.GrenadeHandling} (input owns attack/use while held). */
public final class GrenadeItem extends Item implements PackItem, ChargeItem {
    private volatile GrenadeDef def;

    public GrenadeItem(GrenadeDef def) {
        super(new Item.Properties().stacksTo(def.stack()));
        this.def = def;
    }

    public GrenadeDef def() {
        return def;
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.grenades().get(def.id());
    }

    @Override
    public ChargeSpec charge(ItemStack stack) {
        return def.charge();
    }

    @Override
    public float massKg(ItemStack stack) {
        return def.weightKg();
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.pack(def.id(), tooltip);
    }
}
