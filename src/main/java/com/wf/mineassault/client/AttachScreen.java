package com.wf.mineassault.client;

import com.wf.mineassault.attach.Fit;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.item.GunItem;
import com.wf.mineassault.net.GunTune;
import com.wf.mineassault.net.TuneResult;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Held gun's mount tree: fit from the inventory, remove, slide along rails. No blur: the viewmodel behind shows the
 * result. Every change is a {@link GunTune}; the server's verdict shows in the status line.
 */
public final class AttachScreen extends Screen {
    static final int ROW = 22;
    static final int X = 12;
    static final int PANEL_W = 330;
    @Nullable
    private static AttachScreen open;
    @Nullable
    private GunState shown;
    private Component status = Component.empty();
    private final List<Line> lines = new ArrayList<>();

    private record Line(int y, Component text) {
    }

    public AttachScreen() {
        super(Component.translatable("mineassault.attachments"));
    }

    static void onResult(TuneResult r) {
        if (open != null) {
            open.status = r.refusal().map(f -> Component.translatable("mineassault.refusal."
                    + f.name().toLowerCase())).orElse(Component.translatable("mineassault.tune.ok"));
        }
    }

    @Override
    protected void init() {
        open = this;
        shown = null;
    }

    @Override
    public void removed() {
        open = null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof GunItem)) {
            onClose();
            return;
        }
        GunState s = LocalGun.state(p.getMainHandItem());
        if (!s.equals(shown)) {
            shown = s;
            rebuild(p, ((GunItem) p.getMainHandItem().getItem()).def(), s);
        }
    }

    private void rebuild(LocalPlayer p, GunDef def, GunState s) {
        clearWidgets();
        lines.clear();
        int[] y = {28};
        rows(p, def, s, def.slots(), s.attachments(), new ArrayList<>(), y);
        List<Sights.Sight> sights = Sights.list(def, s);
        Sights.Sight a = Sights.active(def, s);
        lines.add(new Line(y[0] + 4, Component.translatable("mineassault.sights", sights.size(),
                a.path() == null ? "iron" : a.path().getLast().key(), Math.round(a.zeroRange()),
                String.format("%.1f", a.zoom()), Math.round(a.cant()))));
    }

    private void rows(LocalPlayer p, GunDef def, GunState s, Map<Slot, GunDef.SlotDef> defs,
                      Map<Slot, Mount> level, List<Slot> path, int[] y) {
        for (Slot slot : Slot.values()) {
            GunDef.SlotDef sd = defs.get(slot);
            if (sd == null) {
                continue;
            }
            path.add(slot);
            List<Slot> here = List.copyOf(path);
            Mount m = level.get(slot);
            String indent = "  ".repeat(path.size() - 1);
            int x = X + 150;
            if (m != null) {
                String notch = sd.rail() == null ? "" : " @" + m.notch() + "/" + (def.rails().get(sd.rail()).notches() - 1);
                lines.add(new Line(y[0] + 6, Component.literal(indent + slot.key() + ": ")
                        .append(new ItemStack(m.item()).getHoverName()).append(notch)));
                addRenderableWidget(Button.builder(Component.translatable("mineassault.remove"),
                        b -> send(GunTune.Op.REMOVE, here, 0, 0)).bounds(x, y[0], 54, 20).build());
                if (sd.rail() != null) {
                    addRenderableWidget(Button.builder(Component.literal("<"),
                            b -> send(GunTune.Op.SLIDE, here, m.notch() - 1, 0)).bounds(x + 58, y[0], 20, 20).build());
                    addRenderableWidget(Button.builder(Component.literal(">"),
                            b -> send(GunTune.Op.SLIDE, here, m.notch() + 1, 0)).bounds(x + 80, y[0], 20, 20).build());
                }
                y[0] += ROW;
                rows(p, def, s, m.def().slots(), m.children(), path, y);
            } else {
                lines.add(new Line(y[0] + 6, Component.literal(indent + slot.key() + ": -")));
                for (int i : candidates(p.getInventory(), sd)) {
                    ItemStack st = i < 0 ? p.getInventory().offhand.getFirst() : p.getInventory().items.get(i);
                    AttachmentItem a = (AttachmentItem) st.getItem();
                    int notch = Fit.firstNotch(def, s.attachments(), here, a.def());
                    addRenderableWidget(Button.builder(st.getHoverName(), b -> {
                        if (notch < 0) {
                            status = Component.translatable("mineassault.refusal."
                                    + (sd.rail() == null ? "occupied" : "rail_overlap"));
                        } else {
                            send(GunTune.Op.FIT, here, i, notch);
                        }
                    }).bounds(x, y[0], 170, 20).build());
                    y[0] += ROW;
                }
                if (candidates(p.getInventory(), sd).isEmpty()) {
                    y[0] += ROW;
                }
            }
            path.removeLast();
        }
    }

    /** Inventory slots (-1 offhand) holding an attachment {@code sd} accepts, one per kind. */
    private static List<Integer> candidates(Inventory inv, GunDef.SlotDef sd) {
        List<Integer> out = new ArrayList<>();
        List<Object> seen = new ArrayList<>();
        for (int i = -1; i < inv.items.size(); i++) {
            ItemStack st = i < 0 ? inv.offhand.getFirst() : inv.items.get(i);
            if (st.getItem() instanceof AttachmentItem a && sd.accepts().contains(a.def().id())
                    && !seen.contains(a)) {
                seen.add(a);
                out.add(i);
            }
        }
        return out;
    }

    private void send(GunTune.Op op, List<Slot> path, int a, int b) {
        status = Component.translatable("mineassault.tune.sent");
        PacketDistributor.sendToServer(new GunTune(op, path, a, b));
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float pt) {
        g.fill(0, 0, PANEL_W, height, 0x90000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float pt) {
        super.render(g, mouseX, mouseY, pt);
        g.drawString(font, title, X, 10, 0xFFFFFF);
        for (Line l : lines) {
            g.drawString(font, l.text, X, l.y, 0xE0E0E0);
        }
        g.drawString(font, status, X, height - 20, 0xFFD060);
    }
}
