package com.wf.mineassault.pack;

import com.wf.mineassault.pack.client.CompatibilityRowsClient;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Shift tooltip: one icon row per kind; Shift+Ctrl falls back to the named text list. */
public record CompatibilityRows(List<Row> rows) implements TooltipComponent {
    public record Row(Component label, List<ItemStack> icons, Component empty) {
    }

    static boolean ctrlDown() {
        return CompatibilityRowsClient.ctrlDown();
    }
}
