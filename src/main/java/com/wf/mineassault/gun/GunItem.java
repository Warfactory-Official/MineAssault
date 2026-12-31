package com.wf.mineassault.gun;

import com.wf.mineassault.pack.CompatibilityTooltip;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackItem;
import com.wf.mineassault.pack.def.Display;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Maintenance;
import com.wf.mineassault.wear.PartRole;
import com.wf.wflib.barrel.api.Barrels;
import com.wf.wflib.skin.api.Skinnable;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

public final class GunItem extends Item implements PackItem, Skinnable {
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
    public List<Skin> skins() {
        return def.display().skins();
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
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        return CompatibilityTooltip.rows(def).map(r -> r);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        CompatibilityTooltip.gun(def, tooltip, flag);
        GunState s = stack.get(GunContent.GUN_STATE.get());
        if (s != null) {
            Barrels.tooltip(def.barrel(), s.barrel(), tooltip);
            for (PartRole r : def.maintenance().roles()) {
                tooltip.add(Component.translatable("tooltip.mineassault.part." + r.key())
                        .append(": ").append(PartItem.conditionLine(PartWear.condition(def.maintenance(), s, r)))
                        .append(r == PartRole.BARREL ? Component.empty() : Component.literal("  ")
                                .append(PartItem.cleanLine(PartWear.clean(s, r)))));
            }
            float sup = Durability.suppressor(s, true);
            if (sup >= 0) {
                tooltip.add(Component.translatable("tooltip.mineassault.part.suppressor").append(": ")
                        .append(PartItem.conditionLine(sup)));
            }
        }
    }

    /** Server: serial on first tick; hotbar / offhand gun in rain or water wears once per second. */
    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (level.isClientSide || !(entity instanceof Player p)) {
            return;
        }
        GunState s = stack.get(GunContent.GUN_STATE.get());
        if (s == null) {
            return;
        }
        ItemContainerContents parts = stack.remove(GunContent.BUILT_FROM.get());
        if (parts != null) {
            Guns.set(stack, s = Service.built(def, s, parts.nonEmptyItems()));
        }
        if (s.wear().serial() == 0) {
            long serial;
            do {
                serial = level.getRandom().nextLong();
            } while (serial == 0);
            Guns.set(stack, s = s.withWear(s.wear().withSerial(serial)));
        }
        if (level.getGameTime() % 20 != 0 || !Durability.on()
                || !(p.getOffhandItem() == stack || slot < Inventory.getSelectionSize() && p.getInventory().items.get(slot) == stack)) {
            return;
        }
        Maintenance m = def.maintenance();
        float rate = p.isInWater() ? m.swimRate()
                : level.isRainingAt(BlockPos.containing(p.getX(), p.getEyeY(), p.getZ())) ? m.rainRate() : 0;
        if (rate > 0) {
            Guns.set(stack, PartWear.moisten(m, PartWear.apply(m, s, rate), p.isInWater()));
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
