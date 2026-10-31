package com.wf.mineassault.gun.client;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.ContentPack;
import com.wf.wflib.ammo.api.Ammo;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/** WFLib cartridge items are shared across packs, so their variant supplies the pack title. */
public final class PackAmmoTooltip {
    private PackAmmoTooltip() {
    }

    public static void onTooltip(ItemTooltipEvent event) {
        AmmoVariant variant = AmmoItems.variantOf(event.getItemStack());
        if (variant == null) {
            return;
        }
        String source = Ammo.source(variant.id());
        for (ContentPack pack : MineAssault.content().packs()) {
            if (pack.id().equals(source)) {
                event.getToolTip().add(Math.min(1, event.getToolTip().size()),
                        Component.literal(pack.description()).withStyle(ChatFormatting.DARK_GRAY));
                return;
            }
        }
    }
}
