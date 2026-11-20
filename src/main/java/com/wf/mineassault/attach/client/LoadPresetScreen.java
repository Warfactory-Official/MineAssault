package com.wf.mineassault.attach.client;

import com.wf.gemrender.ui.SharpTextScreen;
import com.wf.wflib.magazine.api.LoadPreset;
import com.wf.wflib.magazine.api.Magazine;
import com.wf.wflib.ammo.api.AmmoItems;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.mineassault.gun.FillMag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Main-hand magazine: primary round kind, optional mix kind every nth / last n, then load (server fills). */
public final class LoadPresetScreen extends Screen implements SharpTextScreen {
    private final List<ResourceLocation> kinds = new ArrayList<>();
    private int primary;
    /** -1 = no mix. */
    private int mix = -1;
    private LoadPreset.Pattern pattern = LoadPreset.Pattern.EVERY_NTH;
    private int count = 3;

    public LoadPresetScreen() {
        super(Component.translatable("mineassault.load"));
    }

    @Override
    protected void init() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof Magazine m)) {
            onClose();
            return;
        }
        kinds.clear();
        Inventory inv = p.getInventory();
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack st = i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
            AmmoVariant v = AmmoItems.variantOf(st);
            if (v != null && m.accepts(v) && !kinds.contains(v.id())) {
                kinds.add(v.id());
            }
        }
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        int x = width / 2 - 100;
        int y = height / 2 - 60;
        if (kinds.isEmpty()) {
            return;
        }
        addRenderableWidget(Button.builder(Component.translatable("mineassault.load.primary", name(primary)), b -> {
            primary = (primary + 1) % kinds.size();
            rebuild();
        }).bounds(x, y, 200, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("mineassault.load.mix",
                mix < 0 ? Component.literal("-") : name(mix)), b -> {
            mix = mix + 1 < kinds.size() ? mix + 1 : -1;
            rebuild();
        }).bounds(x, y + 24, 200, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("mineassault.load." + pattern.name().toLowerCase(),
                count), b -> {
            pattern = LoadPreset.Pattern.values()[(pattern.ordinal() + 1) % LoadPreset.Pattern.values().length];
            rebuild();
        }).bounds(x, y + 48, 152, 20).build());
        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            count = Math.max(1, count - 1);
            rebuild();
        }).bounds(x + 156, y + 48, 20, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            count++;
            rebuild();
        }).bounds(x + 180, y + 48, 20, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("mineassault.load.go"), b -> {
            PacketDistributor.sendToServer(new FillMag(kinds.get(primary),
                    mix < 0 ? Optional.empty() : Optional.of(kinds.get(mix)), pattern, count));
            onClose();
        }).bounds(x, y + 76, 200, 20).build());
    }

    private Component name(int i) {
        return AmmoItems.stack(kinds.get(i), 1).getHoverName();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.render(g, mouseX, mouseY, pt);
        g.drawCenteredString(font, kinds.isEmpty() ? Component.translatable("mineassault.load.none") : title,
                width / 2, height / 2 - 80, 0xFFFFFF);
    }
}
