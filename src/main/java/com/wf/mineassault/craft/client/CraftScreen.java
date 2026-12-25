package com.wf.mineassault.craft.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.datafixers.util.Pair;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.GemRenderItemRenderer;
import com.wf.gemrender.ui.SharpTextScreen;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.craft.CraftContent;
import com.wf.mineassault.craft.CraftMenu;
import com.wf.mineassault.craft.CraftRecipe;
import com.wf.mineassault.craft.CraftRequest;
import com.wf.mineassault.craft.Crafting;
import com.wf.mineassault.view.ItemExtensions;
import com.wf.mineassault.view.PackItemAppearance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Tabs + lists from the recipes' {@code group}, grid of results, detail pane: turnable model, costs, craft. */
public final class CraftScreen extends AbstractContainerScreen<CraftMenu> implements SharpTextScreen {
    private static final ResourceLocation PANEL = MineAssault.id("craft/panel"), INSET = MineAssault.id("craft/inset"),
            SLOT = ResourceLocation.withDefaultNamespace("container/slot");
    private static final int PAD = 8, TOP = 42, LIST_W = 88, ROW = 13, CELL = 18, BAR = 4, DETAIL_W = 136, PREVIEW_H = 62;
    private static final int INK = 0xFF404040, FAINT = 0xFF707070, LIT = 0xFFFFFFFF, SHORT = 0xFFB02020, ENOUGH = 0xFF2E6B2E;
    /** Known tabs first, in this order. */
    private static final List<String> TAB_ORDER = List.of("guns", "attachments", "magazines", "rounds", "grenades",
            "armor", "clothing", "backpacks");

    private record Entry(RecipeHolder<CraftRecipe> holder, String tab, String list, String name) {
        CraftRecipe recipe() {
            return holder.value();
        }
    }

    /** Tab -> list -> recipes by name. */
    private final Map<String, Map<String, List<Entry>>> tabs = new TreeMap<>(Comparator
            .comparingInt((String t) -> TAB_ORDER.contains(t) ? TAB_ORDER.indexOf(t) : TAB_ORDER.size())
            .thenComparing(Comparator.naturalOrder()));
    private List<String> lists = List.of();
    private List<Entry> shown = List.of();
    private String tab = "", list = "";
    @Nullable
    private Entry selected;
    private int cols, rows, listScroll, gridScroll, times = 1;
    private float yaw, pitch;
    private boolean turning;
    private EditBox search;
    private Button craft;
    private final Map<SizedIngredient, Optional<Component>> costNames = new IdentityHashMap<>();
    private final Map<PackItemAppearance, GemRenderItemRenderer> renderers = new HashMap<>();

    public CraftScreen(CraftMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    public static void onRecipes() {
        if (Minecraft.getInstance().screen instanceof CraftScreen s) {
            s.load();
            s.rebuildWidgets();
        }
    }

    @Override
    protected void init() {
        cols = Mth.clamp((width - 12 - (3 * PAD + LIST_W + BAR + 2 + DETAIL_W + PAD)) / CELL, 3, 7);
        imageWidth = 4 * PAD + LIST_W + cols * CELL + BAR + 2 + DETAIL_W;
        imageHeight = Mth.clamp(height - 12, 210, 246);
        rows = (imageHeight - TOP - PAD) / CELL;
        super.init();
        if (tabs.isEmpty()) {
            load();
        }
        String typed = search == null ? "" : search.getValue();
        search = new EditBox(font, leftPos + imageWidth - PAD - 100, topPos + 5, 100, 14,
                Component.translatable("mineassault.craft.search"));
        search.setHint(Component.translatable("mineassault.craft.search"));
        search.setValue(typed);
        search.setResponder(s -> refresh());
        addRenderableWidget(search);
        refresh();
        int x = leftPos + PAD;
        for (String t : tabs.keySet()) {
            Component name = tabName(t);
            int w = font.width(name) + 14;
            Button b = addRenderableWidget(Button.builder(name, e -> {
                tab = t;
                list = "";
                search.setValue("");
                refresh();
                rebuildWidgets();
            }).bounds(x, topPos + 22, w, 16).build());
            b.active = !t.equals(tab);
            x += w + 2;
        }
        int y = topPos + imageHeight - PAD - 18, dx = detailX();
        addRenderableWidget(Button.builder(Component.literal("-"), e -> step(-1)).bounds(dx, y, 16, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), e -> step(1)).bounds(dx + 40, y, 16, 18).build());
        craft = addRenderableWidget(Button.builder(Component.translatable("mineassault.craft.craft"), e -> {
            if (selected != null) {
                PacketDistributor.sendToServer(new CraftRequest(selected.holder.id(), times));
            }
        }).bounds(dx + 60, y, DETAIL_W - 60, 18).build());
    }

    private void step(int by) {
        times = Mth.clamp(times + by * (hasShiftDown() ? 10 : 1), 1, Crafting.MAX_TIMES);
    }

    private void load() {
        tabs.clear();
        costNames.clear();
        for (RecipeHolder<CraftRecipe> h : minecraft.level.getRecipeManager().getAllRecipesFor(CraftContent.type(menu.station()))) {
            String[] g = h.value().group().split("/", 2);
            Entry e = new Entry(h, g[0], g.length > 1 ? g[1] : "", h.value().result().getHoverName().getString());
            tabs.computeIfAbsent(e.tab, k -> new TreeMap<>(Comparator.comparing((String l) -> listName(e.tab, l).getString())
                    .thenComparing(Comparator.naturalOrder()))).computeIfAbsent(e.list, k -> new ArrayList<>()).add(e);
        }
        tabs.values().forEach(m -> m.values().forEach(l -> l.sort(Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(e -> e.holder.id()))));
    }

    private void refresh() {
        if (!tabs.containsKey(tab)) {
            tab = tabs.isEmpty() ? "" : tabs.keySet().iterator().next();
        }
        Map<String, List<Entry>> in = tabs.getOrDefault(tab, Map.of());
        lists = List.copyOf(in.keySet());
        if (!in.containsKey(list)) {
            list = lists.isEmpty() ? "" : lists.getFirst();
        }
        String q = search.getValue().toLowerCase(Locale.ROOT).trim();
        shown = q.isEmpty() ? in.getOrDefault(list, List.of())
                : tabs.values().stream().flatMap(m -> m.values().stream()).flatMap(List::stream)
                .filter(e -> e.name.toLowerCase(Locale.ROOT).contains(q)).toList();
        gridScroll = 0;
        ResourceLocation was = selected == null ? null : selected.holder.id();
        select(shown.stream().filter(e -> e.holder.id().equals(was)).findFirst()
                .orElse(shown.isEmpty() ? null : shown.getFirst()));
    }

    private void select(@Nullable Entry e) {
        if (selected == null || e == null || !e.holder.id().equals(selected.holder.id())) {
            times = 1;
            yaw = 0;
            pitch = 8;
        }
        selected = e;
    }

    private static Component tabName(String tab) {
        return Component.translatableWithFallback("mineassault.craft." + tab, pretty(tab));
    }

    private static Component listName(String tab, String list) {
        return Component.translatableWithFallback("mineassault.craft." + tab + "." + list, pretty(list.isEmpty() ? tab : list));
    }

    private static String pretty(String id) {
        return id.isEmpty() ? id : id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1).replace('_', ' ');
    }

    // ------------------------------------------------------------------ layout

    private int listX() {
        return leftPos + PAD;
    }

    private int gridX() {
        return listX() + LIST_W + PAD;
    }

    private int detailX() {
        return leftPos + imageWidth - PAD - DETAIL_W;
    }

    private int listRows() {
        return (rows * CELL - 2) / ROW;
    }

    private int gridRows() {
        return Mth.positiveCeilDiv(shown.size(), cols);
    }

    @Nullable
    private Entry entryAt(double mx, double my) {
        int c = Mth.floor((mx - gridX()) / CELL), r = Mth.floor((my - topPos - TOP) / CELL);
        int i = (r + gridScroll) * cols + c;
        return c >= 0 && c < cols && r >= 0 && r < rows && i < shown.size() ? shown.get(i) : null;
    }

    private int listAt(double mx, double my) {
        int r = Mth.floor((my - topPos - TOP - 1) / ROW);
        return mx >= listX() && mx < listX() + LIST_W && r >= 0 && r < listRows() && r + listScroll < lists.size()
                ? r + listScroll : -1;
    }

    private boolean onPreview(double mx, double my) {
        return mx >= detailX() && mx < detailX() + DETAIL_W && my >= topPos + TOP && my < topPos + TOP + PREVIEW_H;
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        int l = listAt(mx, my);
        if (l >= 0) {
            list = lists.get(l);
            search.setValue("");
            refresh();
            return true;
        }
        Entry e = entryAt(mx, my);
        if (e != null) {
            select(e);
            return true;
        }
        if (onPreview(mx, my)) {
            turning = true;
            return true;
        }
        if (!search.isMouseOver(mx, my)) {
            search.setFocused(false);
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        turning = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (turning) {
            yaw += (float) dx;
            pitch = Mth.clamp(pitch + (float) dy, -80, 80);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int by = (int) -Math.signum(sy);
        if (mx < gridX() - PAD / 2) {
            listScroll = Mth.clamp(listScroll + by, 0, Math.max(0, lists.size() - listRows()));
        } else if (mx < detailX() - PAD / 2) {
            gridScroll = Mth.clamp(gridScroll + by, 0, Math.max(0, gridRows() - rows));
        } else {
            step(-by);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (search.isFocused() && key != InputConstants.KEY_ESCAPE) {
            search.keyPressed(key, scan, mods);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    // ------------------------------------------------------------------ draw

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        craft.active = selected != null && Crafting.affordable(minecraft.player.getInventory(), selected.recipe());
        super.render(g, mx, my, pt);
        Entry e = entryAt(mx, my);
        if (e != null) {
            g.renderTooltip(font, e.recipe().result(), mx, my);
        } else if (selected != null) {
            int i = Mth.floor((my - costsY()) / (double) costRow(selected.recipe()));
            if (mx >= detailX() && mx < detailX() + CELL && i >= 0 && i < selected.recipe().costs().size()) {
                g.renderTooltip(font, shownItem(selected.recipe().costs().get(i)), mx, my);
            }
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float pt, int mx, int my) {
        g.blitSprite(PANEL, leftPos, topPos, imageWidth, imageHeight);
        drawLists(g, mx, my);
        drawGrid(g, mx, my);
        if (selected != null) {
            drawDetail(g, selected.recipe());
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, title, PAD, PAD, INK, false);
    }

    private void drawLists(GuiGraphics g, int mx, int my) {
        int x = listX(), y = topPos + TOP, hover = listAt(mx, my);
        g.blitSprite(INSET, x, y, LIST_W, rows * CELL);
        for (int r = 0; r < listRows() && r + listScroll < lists.size(); r++) {
            String l = lists.get(r + listScroll);
            int ry = y + 1 + r * ROW;
            boolean on = l.equals(list) && search.getValue().isEmpty();
            if (on || r + listScroll == hover) {
                g.fill(x + 1, ry, x + LIST_W - 1, ry + ROW, on ? 0xFF55606A : 0x40FFFFFF);
            }
            g.drawString(font, font.plainSubstrByWidth(listName(tab, l).getString(), LIST_W - 8), x + 4, ry + 3, LIT, on);
        }
        bar(g, x + LIST_W - 3, y + 1, rows * CELL - 2, listScroll, listRows(), lists.size());
    }

    private void drawGrid(GuiGraphics g, int mx, int my) {
        int x = gridX(), y = topPos + TOP;
        Inventory inv = minecraft.player.getInventory();
        Entry hover = entryAt(mx, my);
        for (int i = 0; i < rows * cols; i++) {
            int cx = x + i % cols * CELL, cy = y + i / cols * CELL, k = i + gridScroll * cols;
            g.blitSprite(SLOT, cx, cy, CELL, CELL);
            if (k >= shown.size()) {
                continue;
            }
            Entry e = shown.get(k);
            ItemStack s = e.recipe().result();
            if (e == selected) {
                g.fill(cx + 1, cy + 1, cx + 17, cy + 17, 0xFFE0C060);
            }
            g.renderItem(s, cx + 1, cy + 1);
            g.renderItemDecorations(font, s, cx + 1, cy + 1);
            if (e == hover) {
                g.fill(cx + 1, cy + 1, cx + 17, cy + 17, 200, 0x60FFFFFF);
            } else if (!Crafting.affordable(inv, e.recipe())) {
                g.fill(cx + 1, cy + 1, cx + 17, cy + 17, 200, 0x808B8B8B);
            }
        }
        bar(g, x + cols * CELL + 2, y, rows * CELL, gridScroll, rows, gridRows());
    }

    private static void bar(GuiGraphics g, int x, int y, int h, int at, int visible, int total) {
        if (total > visible) {
            int len = Math.max(8, h * visible / total), top = y + (h - len) * at / (total - visible);
            g.fill(x, y, x + 2, y + h, 0x40000000);
            g.fill(x, top, x + 2, top + len, 0xFFC6C6C6);
        }
    }

    /** Row height: all costs above the buttons. */
    private int costRow(CraftRecipe r) {
        return Math.min(CELL, (topPos + imageHeight - PAD - 20 - costsY()) / r.costs().size());
    }

    private int costsY() {
        return topPos + TOP + PREVIEW_H + 16;
    }

    private void drawDetail(GuiGraphics g, CraftRecipe r) {
        int x = detailX(), y = topPos + TOP;
        g.blitSprite(INSET, x, y, DETAIL_W, PREVIEW_H);
        g.enableScissor(x + 1, y + 1, x + DETAIL_W - 1, y + PREVIEW_H - 1);
        preview(g, r.result(), x + DETAIL_W / 2F, y + PREVIEW_H / 2F);
        g.disableScissor();
        String name = r.result().getHoverName().getString();
        int count = r.result().getCount() * times;
        String n = count > 1 ? " x" + count : "";
        g.drawString(font, font.plainSubstrByWidth(name, DETAIL_W - font.width(n)) + n, x, y + PREVIEW_H + 5, INK, false);
        Inventory inv = minecraft.player.getInventory();
        int row = costRow(r);
        float icon = Math.min(1, row / 16F);
        for (int i = 0; i < r.costs().size(); i++) {
            SizedIngredient c = r.costs().get(i);
            int cy = costsY() + i * row, text = cy + (Math.min(row, 16) - 8) / 2 + 1, need = c.count() * times, have = Crafting.count(inv, c.ingredient());
            g.pose().pushPose();
            g.pose().translate(x + 8 - 8 * icon, cy, 0);
            g.pose().scale(icon, icon, 1);
            g.renderItem(shownItem(c), 0, 0);
            g.pose().popPose();
            String amount = have + "/" + need;
            int w = font.width(amount);
            g.drawString(font, amount, x + DETAIL_W - w, text, have >= need ? ENOUGH : SHORT, false);
            g.drawString(font, font.plainSubstrByWidth(costName(c).getString(), DETAIL_W - w - 24), x + 20, text, FAINT, false);
        }
        String t = Integer.toString(times);
        g.drawString(font, t, x + 28 - font.width(t) / 2, topPos + imageHeight - PAD - 13, INK, false);
    }

    /** Synced ingredients are bare item lists: the tag is found again by its members. */
    private Component costName(SizedIngredient c) {
        return costNames.computeIfAbsent(c, k -> {
            Set<Item> items = Arrays.stream(k.getItems()).map(ItemStack::getItem).collect(Collectors.toSet());
            if (items.size() < 2) {
                return Optional.empty();
            }
            return BuiltInRegistries.ITEM.getTags()
                    .filter(t -> t.getSecond().size() == items.size()
                            && t.getSecond().stream().allMatch(h -> items.contains(h.value())))
                    .map(Pair::getFirst)
                    .min(Comparator.comparing((TagKey<Item> t) -> !t.location().getNamespace().equals("minecraft"))
                            .thenComparing(TagKey::location))
                    .map(t -> Component.translatable("mineassault.craft.any", Component.translatableWithFallback(
                            Tags.getTagTranslationKey(t), pretty(t.location().getPath())).getString().toLowerCase(Locale.ROOT)));
        }).orElseGet(() -> shownItem(c).getHoverName());
    }

    /** Tags: one second per item. */
    private static ItemStack shownItem(SizedIngredient c) {
        ItemStack[] items = c.getItems();
        return items.length == 0 ? ItemStack.EMPTY : items[(int) (System.currentTimeMillis() / 1000 % items.length)];
    }

    private void preview(GuiGraphics g, ItemStack stack, float x, float y) {
        PackItemAppearance app = ItemExtensions.appearance(stack.getItem());
        PoseStack ps = g.pose();
        ps.pushPose();
        if (app == null) {
            ps.translate(x - 24, y - 24, 0);
            ps.scale(3, 3, 1);
            g.renderItem(stack, 0, 0);
            ps.popPose();
            return;
        }
        float[] body = app.guiSize();
        float size = body == null ? PREVIEW_H - 8 : Math.min((DETAIL_W - 12) / body[0], (PREVIEW_H - 8) / body[1]);
        ps.translate(x, y, 400);
        ps.scale(size, -size, size);
        ps.mulPose(Axis.XP.rotationDegrees(pitch));
        ps.mulPose(Axis.YP.rotationDegrees(yaw));
        ps.translate(-0.5F, -0.5F, -0.5F);
        Lighting.setupFor3DItems();
        renderers.computeIfAbsent(app, GemRenderItemRenderer::new).renderByItem(stack, ItemDisplayContext.GUI, ps,
                g.bufferSource(), LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        app.mounts(stack, ItemDisplayContext.GUI, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        g.flush();
        DirectRenderer.flushGui();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        ps.popPose();
    }
}
