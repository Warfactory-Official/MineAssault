package com.wf.mineassault.pack.client;

import com.wf.mineassault.pack.CompatibilityRows;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.neoforged.neoforge.client.event.RegisterClientTooltipComponentFactoriesEvent;

public final class CompatibilityRowsClient implements ClientTooltipComponent {
    private static final int CELL = 18, PER_LINE = 9, GAP = 4;

    private final CompatibilityRows data;

    private CompatibilityRowsClient(CompatibilityRows data) {
        this.data = data;
    }

    public static void register(RegisterClientTooltipComponentFactoriesEvent e) {
        e.register(CompatibilityRows.class, CompatibilityRowsClient::new);
    }

    public static boolean ctrlDown() {
        return Screen.hasControlDown();
    }

    private static boolean shown() {
        return Screen.hasShiftDown() && !Screen.hasControlDown();
    }

    private int labelWidth(Font font) {
        int w = 0;
        for (CompatibilityRows.Row r : data.rows()) {
            w = Math.max(w, font.width(r.label()));
        }
        return w + GAP;
    }

    private static int lines(CompatibilityRows.Row r) {
        return Math.max(1, (r.icons().size() + PER_LINE - 1) / PER_LINE);
    }

    @Override
    public int getHeight() {
        if (!shown()) {
            return 0;
        }
        int h = 2;
        for (CompatibilityRows.Row r : data.rows()) {
            h += r.icons().isEmpty() ? 11 : lines(r) * CELL;
        }
        return h;
    }

    @Override
    public int getWidth(Font font) {
        if (!shown()) {
            return 0;
        }
        int w = 0, label = labelWidth(font);
        for (CompatibilityRows.Row r : data.rows()) {
            w = Math.max(w, label + (r.icons().isEmpty() ? font.width(r.empty())
                    : Math.min(PER_LINE, r.icons().size()) * CELL));
        }
        return w;
    }

    private static void slot(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + CELL, y + CELL, 0xFF5A5A5A);
        g.fill(x, y, x + CELL - 1, y + CELL - 1, 0xFF0E0E0E);
        g.fill(x + 1, y + 1, x + CELL - 1, y + CELL - 1, 0xFF2A2A2A);
    }

    @Override
    public void renderImage(Font font, int x, int y, GuiGraphics g) {
        if (!shown()) {
            return;
        }
        int label = labelWidth(font);
        y += 2;
        for (CompatibilityRows.Row r : data.rows()) {
            if (r.icons().isEmpty()) {
                g.drawString(font, r.label(), x, y, ChatFormatting.GOLD.getColor());
                g.drawString(font, r.empty(), x + label, y, ChatFormatting.GRAY.getColor());
                y += 11;
                continue;
            }
            g.drawString(font, r.label(), x, y + 5, ChatFormatting.GOLD.getColor());
            for (int i = 0; i < r.icons().size(); i++) {
                int ix = x + label + i % PER_LINE * CELL, iy = y + i / PER_LINE * CELL;
                slot(g, ix - 1, iy - 1);
                g.renderItem(r.icons().get(i), ix, iy);
            }
            y += lines(r) * CELL;
        }
    }
}
