package com.wf.mineassault.attach.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.GemRenderItemRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.ui.SharpTextScreen;
import com.wf.mineassault.attach.*;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Guns;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.view.ItemExtensions;
import com.wf.mineassault.view.NodePoints;
import com.wf.mineassault.view.PackItemAppearance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.util.*;

/**
 * Held gun's mount tree: rotatable gun over an inventory-style attachment grid. Slot markers on the gun select a slot;
 * a rail marker drags its attachment along the rail (fitting notches only); the cheek marker drags the ADS eye along
 * CHEEK -> CHEEK_END. Grid click fits or removes. Every change is a {@link GunTune}; the server's verdict shows in the
 * status line.
 */
public final class AttachScreen extends Screen implements SharpTextScreen {
    private static final int CELL = 20, COLS = 9, TAB_H = 14, MARKER = 4;
    private static final float DRAG_DEG_PER_PX = 0.6F;
    @Nullable
    private static AttachScreen open;
    @Nullable
    private GunState shown;
    @Nullable
    private GunDef def;
    private Component status = Component.empty();
    private final List<List<Slot>> paths = new ArrayList<>();
    private int selected;
    private float yaw = 0, pitch = 10, zoom = 1;
    private final List<Entry> entries = new ArrayList<>();
    /** Slot markers parallel to {@link #paths}: x, y GUI px; {@link #NO_MARKER} = none. */
    private float[] markers = new float[0];
    private static final float NO_MARKER = -1e6F;
    /** Rail of the dragged slot, GUI px: start xy, end xy. */
    private final float[] rail = new float[4];
    @Nullable
    private List<Slot> dragging;
    private int dragNotch;
    /** CHEEK -> CHEEK_END, GUI px: start xy, end xy; cheek marker xy ({@link #NO_MARKER} = none). */
    private final float[] cheekLine = new float[4], cheekMarker = {NO_MARKER, NO_MARKER};
    private boolean draggingCheek;
    private int cheekNotch;
    private boolean rotating;
    private final Map<PackItemAppearance, GemRenderItemRenderer> renderers = new HashMap<>();
    private final Vector3f p = new Vector3f(), q = new Vector3f();
    private final Matrix4f socket = new Matrix4f();

    /** Accepted attachment of the selected slot: {@code inv} slot (-1 offhand, -2 none), fitted there. */
    private record Entry(ItemStack stack, AttachmentDef def, int inv, boolean fitted) {
    }

    public AttachScreen() {
        super(Component.translatable("mineassault.attachments"));
    }

    public static void onResult(TuneResult r) {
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
        LocalPlayer pl = Minecraft.getInstance().player;
        if (pl == null || !(pl.getMainHandItem().getItem() instanceof GunItem g)) {
            onClose();
            return;
        }
        GunState s = LocalGun.state(pl.getMainHandItem());
        if (!s.equals(shown) || g.def() != def) {
            shown = s;
            def = g.def();
            rebuild(pl.getInventory(), s);
        }
    }

    private void rebuild(Inventory inv, GunState s) {
        List<Slot> was = selected < paths.size() ? paths.get(selected) : null;
        paths.clear();
        walk(def.slots(), s.attachments(), new ArrayList<>());
        selected = Math.max(0, paths.indexOf(was));
        entries.clear();
        if (paths.isEmpty()) {
            return;
        }
        List<Slot> path = paths.get(selected);
        GunDef.SlotDef sd = Tree.slot(def, s.attachments(), path);
        Mount fitted = Tree.mount(s.attachments(), path);
        boolean creative = Minecraft.getInstance().player.hasInfiniteMaterials();
        for (ResourceLocation id : sd.accepts()) {
            if (!(BuiltInRegistries.ITEM.get(id) instanceof AttachmentItem a)) {
                continue;
            }
            boolean on = fitted != null && fitted.item().value() == a;
            int slot = owned(inv, a);
            if (on || slot > -2 || creative) {
                entries.add(new Entry(new ItemStack(a), a.def(), slot, on));
            }
        }
    }

    private void walk(Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level, List<Slot> path) {
        for (Slot slot : defs.keySet()) {
            path.add(slot);
            paths.add(List.copyOf(path));
            Mount m = level.get(slot);
            if (m != null) {
                walk(m.def().slots(), m.children(), path);
            }
            path.removeLast();
        }
    }

    /** Inventory slot holding {@code a}: -1 offhand, -2 none. */
    private static int owned(Inventory inv, AttachmentItem a) {
        for (int i = 0; i < inv.items.size(); i++) {
            if (inv.items.get(i).getItem() == a) {
                return i;
            }
        }
        return inv.offhand.getFirst().getItem() == a ? -1 : -2;
    }

    // ------------------------------------------------------------------ layout

    private int viewTop() {
        return 22;
    }

    private int viewBottom() {
        return (int) (height * 0.58F);
    }

    private int tabsY() {
        return viewBottom() + 4;
    }

    private int gridX() {
        return (width - COLS * CELL) / 2;
    }

    private int gridY() {
        return tabsY() + TAB_H + 6;
    }

    // ------------------------------------------------------------------ input

    private void send(GunTune.Op op, List<Slot> path, int a, int b) {
        status = Component.translatable("mineassault.tune.sent");
        PacketDistributor.sendToServer(new GunTune(op, path, a, b));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button) || shown == null || button != 0) {
            return true;
        }
        int tab = tabAt(mx, my);
        if (tab >= 0) {
            selected = tab;
            rebuild(Minecraft.getInstance().player.getInventory(), shown);
            return true;
        }
        int e = entryAt(mx, my);
        if (e >= 0) {
            click(entries.get(e));
            return true;
        }
        if (onCheek(mx, my)) {
            draggingCheek = true;
            cheekNotch = shown.cheek();
            return true;
        }
        List<Slot> marker = markerAt(mx, my);
        if (marker != null) {
            selected = paths.indexOf(marker);
            rebuild(Minecraft.getInstance().player.getInventory(), shown);
            Mount m = Tree.mount(shown.attachments(), marker);
            if (m != null && Tree.slot(def, shown.attachments(), marker).rail() != null) {
                dragging = marker;
                dragNotch = m.notch();
            }
            return true;
        }
        rotating = my >= viewTop() && my < viewBottom();
        return true;
    }

    private void click(Entry e) {
        List<Slot> path = paths.get(selected);
        if (e.fitted) {
            send(GunTune.Op.REMOVE, path, 0, 0);
            return;
        }
        Mount current = Tree.mount(shown.attachments(), path);
        Map<Slot, Mount> tree = current == null ? shown.attachments() : Tree.with(shown.attachments(), path, null);
        int notch = Fit.seatNotch(def, tree, path, e.def);
        if (notch < 0) {
            status = Component.translatable("mineassault.refusal."
                    + (Tree.slot(def, tree, path).rail() == null ? "occupied" : "rail_range"));
            return;
        }
        if (e.inv == -2 && !Minecraft.getInstance().player.hasInfiniteMaterials()) {
            status = Component.translatable("mineassault.attach.not_owned");
            return;
        }
        if (current != null) {
            send(GunTune.Op.REMOVE, path, 0, 0);
        }
        if (e.inv == -2) {
            send(GunTune.Op.SPAWN, path, BuiltInRegistries.ITEM.getId(e.stack.getItem()), notch);
        } else {
            send(GunTune.Op.FIT, path, e.inv, notch);
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragging != null) {
            dragNotch = nearestNotch(dragging, mx, my);
            return true;
        }
        if (draggingCheek) {
            cheekNotch = Math.clamp(Math.round(along(cheekLine, mx, my) * def.cheekLengthMm() / GunDef.Rail.PITCH_MM),
                    0, def.cheekNotches() - 1);
            return true;
        }
        if (rotating) {
            yaw += (float) dx * DRAG_DEG_PER_PX;
            pitch = Math.clamp(pitch + (float) dy * DRAG_DEG_PER_PX, -85, 85);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (dragging != null) {
            Mount m = Tree.mount(shown.attachments(), dragging);
            if (m != null && dragNotch != m.notch()) {
                send(GunTune.Op.SLIDE, dragging, dragNotch, 0);
            }
            dragging = null;
        }
        if (draggingCheek && cheekNotch != shown.cheek()) {
            send(GunTune.Op.CHEEK, List.of(), cheekNotch, 0);
        }
        draggingCheek = false;
        rotating = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (my < viewBottom()) {
            zoom = Math.clamp(zoom * (float) Math.pow(1.1, sy), 0.5F, 4);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    /** Fitting notch of the mount at {@code path} nearest the cursor's projection on the drawn rail; kept if none. */
    private int nearestNotch(List<Slot> path, double mx, double my) {
        GunDef.SlotDef sd = Tree.slot(def, shown.attachments(), path);
        float t = along(rail, mx, my);
        if (Float.isNaN(t)) {
            return dragNotch;
        }
        float want = t * def.railLengthMm(sd.rail()) / GunDef.Rail.PITCH_MM;
        Mount m = Tree.mount(shown.attachments(), path);
        int best = dragNotch;
        for (int k = 0; k < def.railNotches(sd.rail()); k++) {
            if (Fit.check(def, shown.attachments(), path, m.def(), k, true) == null
                    && Math.abs(k - want) < Math.abs(best - want)) {
                best = k;
            }
        }
        return best;
    }

    /** Cursor projected on {@code line} (start xy, end xy), 0 at start, 1 at end; NaN when it is under 1 px. */
    private static float along(float[] line, double mx, double my) {
        float bx = line[2] - line[0], by = line[3] - line[1];
        float len = bx * bx + by * by;
        return len < 1 ? Float.NaN : (float) (((mx - line[0]) * bx + (my - line[1]) * by) / len);
    }

    private boolean onCheek(double mx, double my) {
        return Math.abs(mx - cheekMarker[0]) <= MARKER + 2 && Math.abs(my - cheekMarker[1]) <= MARKER + 2;
    }

    private int tabAt(double mx, double my) {
        if (my < tabsY() || my >= tabsY() + TAB_H) {
            return -1;
        }
        int x = tabsX();
        for (int i = 0; i < paths.size(); i++) {
            int w = font.width(tabName(paths.get(i))) + 8;
            if (mx >= x && mx < x + w) {
                return i;
            }
            x += w + 2;
        }
        return -1;
    }

    private int tabsX() {
        int w = -2;
        for (List<Slot> path : paths) {
            w += font.width(tabName(path)) + 10;
        }
        return (width - w) / 2;
    }

    private int entryAt(double mx, double my) {
        int cx = (int) Math.floor((mx - gridX()) / CELL), cy = (int) Math.floor((my - gridY()) / CELL);
        int i = cy * COLS + cx;
        return cx < 0 || cx >= COLS || cy < 0 || i >= entries.size() ? -1 : i;
    }

    @Nullable
    private List<Slot> markerAt(double mx, double my) {
        for (int i = 0; i * 2 < markers.length && i < paths.size(); i++) {
            if (Math.abs(mx - markers[i * 2]) <= MARKER + 2 && Math.abs(my - markers[i * 2 + 1]) <= MARKER + 2) {
                return paths.get(i);
            }
        }
        return null;
    }

    /** Untranslated mount point => its key, {@code _} -> space, capitalized. */
    private static Component slotName(Slot slot) {
        String k = slot.key().replace('_', ' ');
        return Component.translatableWithFallback("mineassault.slot." + slot.key(),
                Character.toUpperCase(k.charAt(0)) + k.substring(1));
    }

    private static Component tabName(List<Slot> path) {
        Component c = slotName(path.getFirst());
        for (int i = 1; i < path.size(); i++) {
            c = Component.translatable("mineassault.attach.nested", c, slotName(path.get(i)));
        }
        return c;
    }

    // ------------------------------------------------------------------ draw

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        super.renderBackground(g, mx, my, pt);
        g.fill(0, 0, width, height, 0x90000000);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        LocalPlayer pl = Minecraft.getInstance().player;
        if (shown == null || pl == null || !(pl.getMainHandItem().getItem() instanceof GunItem)) {
            return;
        }
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        ItemStack gun = pl.getMainHandItem().copy();
        if (dragging != null) {
            Mount m = Tree.mount(shown.attachments(), dragging);
            Guns.set(gun, shown.withTree(Tree.with(shown.attachments(), dragging, m.withNotch(dragNotch))));
        }
        drawGun(g, gun);
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        if (app != null && NodePoints.enabled()) {
            NodePoints.INSTANCE.screenBegin();
            app.nodes(gun, NodePoints.INSTANCE);
            NodePoints.INSTANCE.drawScreen(g);
        }
        drawMarkers(g, gun, mx, my);
        drawTabs(g, mx, my);
        drawGrid(g, mx, my);
        g.drawCenteredString(font, status, width / 2, height - 14, 0xFFD060);
    }

    private void drawGun(GuiGraphics g, ItemStack gun) {
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        if (app == null) {
            return;
        }
        GemRenderItemRenderer r = renderers.computeIfAbsent(app, GemRenderItemRenderer::new);
        float size = Math.min(width - 40, (viewBottom() - viewTop()) * 2.2F) * zoom;
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(width / 2F, (viewTop() + viewBottom()) / 2F, 400);
        ps.scale(size, -size, size);
        ps.mulPose(Axis.XP.rotationDegrees(pitch));
        ps.mulPose(Axis.YP.rotationDegrees(yaw));
        ps.translate(-0.5F, -0.5F, -0.5F);
        Lighting.setupFor3DItems();
        r.renderByItem(gun, ItemDisplayContext.GUI, ps, g.bufferSource(), LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY);
        app.mounts(gun, ItemDisplayContext.GUI, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        g.flush();
        DirectRenderer.flush(DirectPass.GUI);
        // Gun depth spans z 400 +- size/2: overlays drawn later would fail the depth test.
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        ps.popPose();
        Lighting.setupFor3DItems();
    }

    /** Gun-level slot markers at their sockets (rail: the mount's notch, else the rail's middle). */
    private void drawMarkers(GuiGraphics g, ItemStack gun, int mx, int my) {
        List<Slot> hover = markerAt(mx, my);
        markers = new float[paths.size() * 2];
        Arrays.fill(markers, NO_MARKER);
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        Matrix4f[] palette = app == null ? null : app.idlePalette();
        GemRenderGltfModel model = app == null ? null : app.model(gun, ItemDisplayContext.GUI);
        if (palette == null || model == null) {
            return;
        }
        GunState s = Guns.state(gun);
        Matrix4fc placed = app.placed();
        drawCheek(g, palette, placed, s, mx, my);
        for (int i = 0; i < paths.size(); i++) {
            List<Slot> path = paths.get(i);
            if (path.size() != 1) {
                continue;
            }
            GunDef.SlotDef sd = def.slots().get(path.getFirst());
            Mount m = s.attachments().get(path.getFirst());
            boolean onRail = sd.rail() != null && railEnds(model, palette, sd.rail(), placed);
            if (onRail) {
                float t = m != null ? m.notch() * GunDef.Rail.PITCH_MM / def.railLengthMm(sd.rail()) : 0.5F;
                if (dragging != null && dragging.equals(path)) {
                    drawRail(g, path, m);
                }
                p.set(rail[0] + (rail[2] - rail[0]) * t, rail[1] + (rail[3] - rail[1]) * t, 0);
            } else if (!socket(model, palette, path.getFirst(), sd)) {
                continue;
            } else {
                placed.transformPosition(socket.getTranslation(p));
            }
            markers[i * 2] = p.x;
            markers[i * 2 + 1] = p.y;
            int c = i == selected ? 0xFFFFD060 : m != null ? 0xFF60E060 : 0xFFB0B0B0;
            int x = Math.round(p.x), y = Math.round(p.y);
            g.fill(x - MARKER - 1, y - MARKER - 1, x + MARKER + 1, y + MARKER + 1, 0xFF000000);
            g.fill(x - MARKER, y - MARKER, x + MARKER, y + MARKER, c);
            if (path.equals(hover)) {
                List<Component> lines = new ArrayList<>();
                lines.add(slotName(path.getFirst()));
                lines.add(m == null ? Component.translatable("mineassault.attach.empty")
                        : new ItemStack(m.item()).getHoverName());
                if (m != null && onRail) {
                    lines.add(Component.translatable("mineassault.attach.drag"));
                }
                g.renderComponentTooltip(font, lines, mx, my);
            }
        }
    }

    /** Cheek marker at the picked ADS eye notch; notch ticks while dragged. None without CHEEK_END. */
    private void drawCheek(GuiGraphics g, Matrix4f[] palette, Matrix4fc placed, GunState s, int mx, int my) {
        cheekMarker[0] = cheekMarker[1] = NO_MARKER;
        int n = def.cheekNotches();
        if (n < 2) {
            return;
        }
        placed.transformPosition(palette[def.semanticRig().require(RigRole.CHEEK).nodeSlot()].getTranslation(p));
        placed.transformPosition(palette[def.semanticRig().require(RigRole.CHEEK_END).nodeSlot()].getTranslation(q));
        cheekLine[0] = p.x;
        cheekLine[1] = p.y;
        cheekLine[2] = q.x;
        cheekLine[3] = q.y;
        float len = def.cheekLengthMm();
        if (draggingCheek) {
            for (int k = 0; k < n; k++) {
                float t = k * GunDef.Rail.PITCH_MM / len;
                int x = Math.round(p.x + (q.x - p.x) * t), y = Math.round(p.y + (q.y - p.y) * t);
                g.fill(x - 1, y - 1, x + 1, y + 1, 0xFF60C0FF);
            }
        }
        float t = Math.min(draggingCheek ? cheekNotch : s.cheek(), n - 1) * GunDef.Rail.PITCH_MM / len;
        cheekMarker[0] = p.x + (q.x - p.x) * t;
        cheekMarker[1] = p.y + (q.y - p.y) * t;
        int x = Math.round(cheekMarker[0]), y = Math.round(cheekMarker[1]);
        g.fill(x - MARKER - 1, y - MARKER - 1, x + MARKER + 1, y + MARKER + 1, 0xFF000000);
        g.fill(x - MARKER, y - MARKER, x + MARKER, y + MARKER, 0xFF60C0FF);
        if (!draggingCheek && onCheek(mx, my)) {
            g.renderComponentTooltip(font, List.of(Component.translatable("mineassault.attach.cheek"),
                    Component.translatable("mineassault.attach.cheek_drag")), mx, my);
        }
    }

    /** Fitting notches of the dragged mount along the drawn rail: green fits, red refused. */
    private void drawRail(GuiGraphics g, List<Slot> path, Mount m) {
        GunDef.SlotDef sd = def.slots().get(path.getFirst());
        int n = def.railNotches(sd.rail());
        float len = def.railLengthMm(sd.rail());
        for (int k = 0; k < n; k++) {
            float t = k * GunDef.Rail.PITCH_MM / len;
            int x = Math.round(rail[0] + (rail[2] - rail[0]) * t), y = Math.round(rail[1] + (rail[3] - rail[1]) * t);
            boolean fits = Fit.check(def, shown.attachments(), path, m.def(), k, true) == null;
            g.fill(x - 1, y - 1, x + 1, y + 1, fits ? 0xFF40E040 : 0xFFE04040);
        }
    }

    /** Rail {@code id} start / end -> {@link #rail}, GUI px. */
    private boolean railEnds(GemRenderGltfModel model, Matrix4f[] palette, String id, Matrix4fc placed) {
        SemanticInterface semantic = def.semanticRig().interfaceById(id);
        int a = semantic.require(RigRole.RAIL_START).nodeSlot();
        int b = semantic.require(RigRole.RAIL_END).nodeSlot();
        placed.transformPosition(palette[a].getTranslation(p));
        placed.transformPosition(palette[b].getTranslation(q));
        rail[0] = p.x;
        rail[1] = p.y;
        rail[2] = q.x;
        rail[3] = q.y;
        return true;
    }

    /** Fixed gun-level socket of {@code slot} -> {@link #socket}, model space; false none. */
    private boolean socket(GemRenderGltfModel model, Matrix4f[] palette, Slot slot, GunDef.SlotDef sd) {
        return SemanticMount.socket(def.semanticRig(), slot.key(), palette, socket) != null;
    }

    private void drawTabs(GuiGraphics g, int mx, int my) {
        int x = tabsX(), y = tabsY();
        int hover = tabAt(mx, my);
        for (int i = 0; i < paths.size(); i++) {
            Component name = tabName(paths.get(i));
            int w = font.width(name) + 8;
            int bg = i == selected ? 0xC0806020 : i == hover ? 0xC0404040 : 0xC0202020;
            g.fill(x, y, x + w, y + TAB_H, bg);
            boolean fitted = Tree.mount(shown.attachments(), paths.get(i)) != null;
            g.drawString(font, name, x + 4, y + 3, fitted ? 0xFF80F080 : 0xFFE0E0E0);
            x += w + 2;
        }
    }

    private void drawGrid(GuiGraphics g, int mx, int my) {
        int x0 = gridX(), y0 = gridY();
        int rows = Math.max(1, (entries.size() + COLS - 1) / COLS);
        g.fill(x0 - 4, y0 - 4, x0 + COLS * CELL + 4, y0 + rows * CELL + 4, 0xC0101010);
        if (entries.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("mineassault.attach.none"), width / 2, y0 + 6, 0xFFA0A0A0);
            return;
        }
        int hover = entryAt(mx, my);
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            int x = x0 + (i % COLS) * CELL, y = y0 + (i / COLS) * CELL;
            int frame = e.fitted ? 0xFF40C040 : i == hover ? 0xFFFFFFFF : 0xFF505050;
            g.fill(x, y, x + CELL - 1, y + CELL - 1, frame);
            g.fill(x + 1, y + 1, x + CELL - 2, y + CELL - 2, e.inv == -2 && !e.fitted ? 0xFF201818 : 0xFF2A2A2A);
            g.renderItem(e.stack, x + 1, y + 1);
        }
        if (hover >= 0) {
            Entry e = entries.get(hover);
            List<Component> lines = new ArrayList<>(getTooltipFromItem(Minecraft.getInstance(), e.stack));
            lines.add(Component.translatable(e.fitted ? "mineassault.attach.remove"
                    : e.inv == -2 && !Minecraft.getInstance().player.hasInfiniteMaterials()
                    ? "mineassault.attach.not_owned" : "mineassault.attach.install"));
            g.renderComponentTooltip(font, lines, mx, my);
        }
    }
}
