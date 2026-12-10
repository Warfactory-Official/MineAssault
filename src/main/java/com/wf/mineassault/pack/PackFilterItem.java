package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.ArmorDef;
import com.wf.mineassault.pack.def.Display;
import com.wf.wflib.respiration.api.Respiration;
import com.wf.wflib.respiration.api.RespiratorFilter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;

/** WFLib respirator filter from an armour def with slot {@code filter}; ratings follow {@code /reload}. */
public final class PackFilterItem extends Item implements RespiratorFilter, PackItem {
    private volatile ArmorDef def;

    public PackFilterItem(ArmorDef def) {
        super(new Properties().stacksTo(1).durability(def.durability() * 20));
        this.def = def;
    }

    public ArmorDef def() {
        return def;
    }

    @Override
    public double rating(ItemStack stack, ResourceLocation threat) {
        return def.rating().getOrDefault(threat, 0.0);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        def.rating().entrySet().stream().sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).forEach(r ->
                tooltip.add(Component.translatable("mineassault.filter.rating",
                        Component.translatable("threat." + r.getKey().getNamespace() + "." + r.getKey().getPath()),
                        Math.round(r.getValue() * 100)).withStyle(ChatFormatting.GRAY)));
        tooltip.add(Respiration.spent(stack)
                ? Component.translatable("mineassault.filter.spent").withStyle(ChatFormatting.RED)
                : Component.translatable("mineassault.filter.life",
                String.format(Locale.ROOT, "%.0f", (stack.getMaxDamage() - stack.getDamageValue()) / 20.0))
                .withStyle(ChatFormatting.GRAY));
    }

    @Override
    public Display display() {
        return def.display();
    }

    @Override
    public OptionalDouble weightKg() {
        return def.massKg() > 0 ? OptionalDouble.of(def.massKg()) : OptionalDouble.empty();
    }

    @Override
    public ResourceLocation defId() {
        return def.id();
    }

    @Override
    public void rebind(Content content) {
        def = content.armor().get(def.id());
    }
}
