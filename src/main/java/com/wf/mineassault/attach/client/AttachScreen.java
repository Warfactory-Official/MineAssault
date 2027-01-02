package com.wf.mineassault.attach.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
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
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.view.ItemExtensions;
import com.wf.mineassault.view.NodePoints;
import com.wf.mineassault.view.PackItemAppearance;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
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
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.*;

/**
 * Held gun's mount tree over the world: anchor per slot on the rotatable gun, leader line -> slot tile (rows above /
 * below the gun, ordered by anchor x). Tile click -> picker of accepted attachments (click fits / removes). Rail anchor
 * drags its attachment along the rail (fitting notches only); cheek marker drags the ADS eye along CHEEK -> CHEEK_END.
 * Every change is a {@link GunTune}; the server's verdict shows in the panel.
 */
public final class AttachScreen extends Screen implements SharpTextScreen {
    private static final int CELL = 20, PICK_COLS = 6, MARKER = 3, TILE = 32, GAP = 4, EDGE = 8, PANEL_H = 26;
    private static final int TILE_BG = 0xE0141B1E, TILE_EDGE = 0xFF6B7478, ANCHOR = 0xFF20E020, PICKED = 0xFFFFD060;
    private static final float DRAG_DEG_PER_PX = 0.6F;
    /** Fit jolt: damped spring {@code e^(-t / TAU) sin(2 pi HZ t)}; drop in GUI px, roll in deg. */
    private static final float JOLT_HZ = 9, JOLT_TAU_S = 0.09F, JOLT_S = 0.6F, JOLT_PX = 7, JOLT_DEG = 3;
    private long joltNanos = Long.MIN_VALUE;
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
    private static final int EYE_PX = 4;
    /** Rail per entry of {@link #paths}, GUI px: start xy, end xy; {@link #NO_MARKER} = not on a rail. */
    private float[] rails = new float[0];
    @Nullable
    private List<Slot> dragging;
    private int dragNotch;
    /** CHEEK -> CHEEK_END, GUI px: start xy, end xy; cheek marker xy ({@link #NO_MARKER} = none). */
    private final float[] cheekLine = new float[4], cheekMarker = {NO_MARKER, NO_MARKER};
    private boolean draggingCheek;
    private int cheekNotch;
    /** ADS eye of each fitted sight mount, rebuilt per frame. */
    private final List<EyeLine> eyes = new ArrayList<>();
    @Nullable
    private List<Slot> draggingEye;
    private int eyeNotch;
    private boolean rotating;
    /** Tile per entry of {@link #paths}: x, y GUI px (top-left). */
    private int[] tileXY = new int[0];
    private boolean[] tileTop = new boolean[0];
    /** Open picker: entry grid x, y, columns; null = closed. */
    @Nullable
    private int[] pick;
    private final Map<PackItemAppearance, GemRenderItemRenderer> renderers = new HashMap<>();
    private final Vector3f p = new Vector3f(), q = new Vector3f();
    private final Matrix4f socket = new Matrix4f();

    /** Accepted attachment of the selected slot: {@code inv} slot (-1 offhand, -2 none), fitted there. */
    private record Entry(ItemStack stack, AttachmentDef def, int inv, boolean fitted) {
    }

    /** GUI px: {@code range} = front limit xy, rear limit xy; {@code lens} xy; {@code eye} xy. */
    private record EyeLine(List<Slot> path, EyeRelief relief, float[] range, float[] lens, float[] eye) {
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

    /** HUD + viewmodel hidden while open (F1); restored on close. */
    private boolean hidGui;

    @Override
    protected void init() {
        open = this;
        shown = null;
        if (!hidGui) {
            hidGui = !Minecraft.getInstance().options.hideGui;
            Minecraft.getInstance().options.hideGui = true;
        }
    }

    @Override
    public void removed() {
        open = null;
        if (hidGui) {
            Minecraft.getInstance().options.hideGui = false;
            hidGui = false;
        }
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
            if (shown != null && g.def() == def && count(s.attachments()) > count(shown.attachments())) {
                joltNanos = System.nanoTime();
            }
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

    private static int count(Map<Slot, Mount> level) {
        int n = level.size();
        for (Mount m : level.values()) {
            n += count(m.children());
        }
        return n;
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

    private float gunY() {
        return height * 0.47F;
    }

    /**
     * Tiles: highest ceil(n / 2) anchors -> top band, rest + unanchored -> bottom. Band row = anchor x order, spread
     * evenly across the screen => lines never cross.
     */
    private void layout() {
        int n = paths.size();
        tileXY = new int[n * 2];
        tileTop = new boolean[n];
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingDouble(i -> markers[i * 2] == NO_MARKER ? Float.MAX_VALUE : markers[i * 2 + 1]));
        int up = (n + 1) / 2;
        for (int k = 0; k < n; k++) {
            int i = order.get(k);
            tileTop[i] = k < up && markers[i * 2] != NO_MARKER;
        }
        List<Integer> top = new ArrayList<>(), bottom = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            (tileTop[i] ? top : bottom).add(i);
        }
        rows(top, true);
        rows(bottom, false);
    }

    private void rows(List<Integer> tiles, boolean top) {
        if (tiles.isEmpty()) {
            return;
        }
        tiles.sort(Comparator.comparingDouble(i -> markers[i * 2] == NO_MARKER ? Float.MAX_VALUE : markers[i * 2]));
        int cap = Math.max(1, (width - 2 * EDGE + GAP) / (TILE + GAP));
        int rows = (tiles.size() + cap - 1) / cap, per = (tiles.size() + rows - 1) / rows;
        for (int r = 0; r < rows; r++) {
            List<Integer> row = tiles.subList(r * per, Math.min(tiles.size(), (r + 1) * per));
            int y = top ? EDGE + PANEL_H + 6 + r * (TILE + GAP) : height - EDGE - TILE - r * (TILE + GAP);
            float step = Math.clamp((width - 2F * EDGE) / row.size(), TILE + GAP, TILE * 3.5F);
            float x0 = width / 2F - step * row.size() / 2 + (step - TILE) / 2;
            for (int k = 0; k < row.size(); k++) {
                tileXY[row.get(k) * 2] = Math.round(x0 + k * step);
                tileXY[row.get(k) * 2 + 1] = y;
            }
        }
    }

    private void openPicker() {
        int i = selected, cols = Math.clamp(entries.size(), 1, PICK_COLS), rows = Math.max(1, (entries.size() + cols - 1) / cols);
        int w = cols * CELL + 8, h = rows * CELL + 8 + 12;
        int x = Math.clamp(tileXY[i * 2] + TILE / 2 - w / 2, EDGE, width - EDGE - w);
        int y = tileTop[i] ? tileXY[i * 2 + 1] + TILE + 4 : tileXY[i * 2 + 1] - h - 4;
        pick = new int[]{x + 4, y + 16, cols};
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
        if (pick != null) {
            int e = entryAt(mx, my);
            if (e >= 0) {
                click(entries.get(e));
                return true;
            }
            boolean inside = onPicker(mx, my);
            pick = null;
            if (inside) {
                return true;
            }
        }
        int tile = tileAt(mx, my);
        if (tile >= 0) {
            selected = tile;
            rebuild(Minecraft.getInstance().player.getInventory(), shown);
            openPicker();
            return true;
        }
        EyeLine eye = eyeAt(mx, my);
        if (eye != null) {
            draggingEye = eye.path;
            eyeNotch = Tree.mount(shown.attachments(), eye.path).relief();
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
        rotating = true;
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
        Map<Slot, Mount> room = Fit.roomBehind(def, tree, path, e.def);
        int notch = Fit.seatNotch(def, room, path, e.def);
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
        room.forEach((slot, m) -> {
            if (m.notch() != tree.get(slot).notch()) {
                send(GunTune.Op.SLIDE, List.of(slot), m.notch(), 0);
            }
        });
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
        if (draggingEye != null) {
            for (EyeLine x : eyes) {
                float t = x.path.equals(draggingEye) ? along(x.range, mx, my) : Float.NaN;
                if (!Float.isNaN(t)) {
                    eyeNotch = x.relief.notch(x.relief.hi() + (x.relief.lo() - x.relief.hi()) * Math.clamp(t, 0, 1));
                }
            }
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
        if (draggingEye != null) {
            Mount m = Tree.mount(shown.attachments(), draggingEye);
            if (m != null && eyeNotch != m.relief()) {
                send(GunTune.Op.RELIEF, draggingEye, eyeNotch, 0);
            }
            draggingEye = null;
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
        if (pick == null || !onPicker(mx, my)) {
            zoom = Math.clamp(zoom * (float) Math.pow(1.1, sy), 0.5F, 4);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    /** Fitting notch of the mount at {@code path} nearest the cursor's projection on the drawn rail; kept if none. */
    private int nearestNotch(List<Slot> path, double mx, double my) {
        GunDef.SlotDef sd = Tree.slot(def, shown.attachments(), path);
        int i = paths.indexOf(path);
        float t = i < 0 || rails[i * 4] == NO_MARKER ? Float.NaN : along(Arrays.copyOfRange(rails, i * 4, i * 4 + 4), mx, my);
        if (Float.isNaN(t)) {
            return dragNotch;
        }
        float want = t * Fit.railLengthMm(def, shown.attachments(), path) / GunDef.Rail.PITCH_MM;
        Mount m = Tree.mount(shown.attachments(), path);
        int best = dragNotch;
        for (int k = 0; k < Fit.railNotches(def, shown.attachments(), path); k++) {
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

    @Nullable
    private EyeLine eyeAt(double mx, double my) {
        for (EyeLine x : eyes) {
            if (Math.abs(mx - x.eye[0]) <= EYE_PX + 2 && Math.abs(my - x.eye[1]) <= EYE_PX + 2) {
                return x;
            }
        }
        return null;
    }

    private boolean onCheek(double mx, double my) {
        return Math.abs(mx - cheekMarker[0]) <= MARKER + 2 && Math.abs(my - cheekMarker[1]) <= MARKER + 2;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ESCAPE && pick != null) {
            pick = null;
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private int tileAt(double mx, double my) {
        for (int i = 0; i * 2 < tileXY.length; i++) {
            int x = tileXY[i * 2], y = tileXY[i * 2 + 1];
            if (mx >= x && mx < x + TILE && my >= y && my < y + TILE) {
                return i;
            }
        }
        return -1;
    }

    private boolean onPicker(double mx, double my) {
        int rows = Math.max(1, (entries.size() + pick[2] - 1) / pick[2]);
        return mx >= pick[0] - 4 && mx < pick[0] + pick[2] * CELL + 4 && my >= pick[1] - 16 && my < pick[1] + rows * CELL + 4;
    }

    private int entryAt(double mx, double my) {
        if (pick == null) {
            return -1;
        }
        int cx = (int) Math.floor((mx - pick[0]) / CELL), cy = (int) Math.floor((my - pick[1]) / CELL);
        int i = cy * pick[2] + cx;
        return cx < 0 || cx >= pick[2] || cy < 0 || i >= entries.size() ? -1 : i;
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
        g.fill(0, 0, width, height, 0x40000000);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        LocalPlayer pl = Minecraft.getInstance().player;
        if (shown == null || pl == null || !(pl.getMainHandItem().getItem() instanceof GunItem)) {
            return;
        }
        ItemStack gun = pl.getMainHandItem().copy();
        if (dragging != null) {
            Mount m = Tree.mount(shown.attachments(), dragging);
            Guns.set(gun, shown.withTree(Tree.with(shown.attachments(), dragging, m.withNotch(dragNotch))));
        } else if (draggingEye != null && Tree.mount(shown.attachments(), draggingEye) != null) {
            Guns.set(gun, shown.withTree(Tree.with(shown.attachments(), draggingEye,
                    Tree.mount(shown.attachments(), draggingEye).withRelief(eyeNotch))));
        }
        drawGun(g, gun);
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        if (app != null && NodePoints.enabled()) {
            NodePoints.INSTANCE.screenBegin();
            app.nodes(gun, NodePoints.INSTANCE);
            NodePoints.INSTANCE.drawScreen(g);
        }
        drawMarkers(g, gun, mx, my);
        layout();
        drawTiles(g, mx, my);
        drawPanel(g, pl.getMainHandItem());
        drawPicker(g, mx, my);
        markerTooltip(g, gun, mx, my);
        eyeTooltip(g, mx, my);
    }

    private void drawGun(GuiGraphics g, ItemStack gun) {
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        if (app == null) {
            return;
        }
        GemRenderItemRenderer r = renderers.computeIfAbsent(app, GemRenderItemRenderer::new);
        float size = Math.min(width * 0.8F, height * 1.4F) * zoom;
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(width / 2F, gunY(), 400);
        float t = (System.nanoTime() - joltNanos) / 1e9F;
        if (t >= 0 && t < JOLT_S) {
            float k = (float) (Math.exp(-t / JOLT_TAU_S) * Math.sin(2 * Math.PI * JOLT_HZ * t));
            ps.translate(0, k * JOLT_PX, 0);
            ps.mulPose(Axis.ZP.rotationDegrees(k * JOLT_DEG));
        }
        ps.scale(size, -size, size);
        ps.mulPose(Axis.XP.rotationDegrees(pitch));
        ps.mulPose(Axis.YP.rotationDegrees(yaw));
        ps.translate(-0.5F, -0.5F, -0.5F);
        Lighting.setupFor3DItems();
        r.renderByItem(gun, ItemDisplayContext.GUI, ps, g.bufferSource(), LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY);
        app.mounts(gun, ItemDisplayContext.GUI, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        g.flush();
        DirectRenderer.flushGui();
        // Gun depth spans z 400 +- size/2: overlays drawn later would fail the depth test.
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        ps.popPose();
        Lighting.setupFor3DItems();
    }

    /**
     * Slot anchors: gun sockets / rails posed (palette), nested ones at the parent attachment's rest frame
     * ({@link MountChain}); rail slot => the mount's notch, empty => the rail's middle.
     */
    private void drawMarkers(GuiGraphics g, ItemStack gun, int mx, int my) {
        markers = new float[paths.size() * 2];
        rails = new float[paths.size() * 4];
        Arrays.fill(markers, NO_MARKER);
        Arrays.fill(rails, NO_MARKER);
        eyes.clear();
        PackItemAppearance app = ItemExtensions.appearance(gun.getItem());
        Matrix4f[] palette = app == null ? null : app.idlePalette();
        GemRenderGltfModel model = app == null ? null : app.model(gun, ItemDisplayContext.GUI);
        if (palette == null || model == null) {
            return;
        }
        GunState s = Guns.state(gun);
        Matrix4fc placed = app.placed();
        drawCheek(g, palette, placed, s, mx, my);
        drawEyes(g, placed, s);
        for (int i = 0; i < paths.size(); i++) {
            List<Slot> path = paths.get(i);
            GunDef.SlotDef sd = Tree.slot(def, s.attachments(), path);
            Mount m = Tree.mount(s.attachments(), path);
            List<Slot> up = path.subList(0, path.size() - 1);
            Mount parent = up.isEmpty() ? null : Tree.mount(s.attachments(), up);
            if (!up.isEmpty() && parent == null) {
                continue;
            }
            SemanticRig rig = parent == null ? def.semanticRig() : parent.def().semanticRig();
            Matrix4f frame = new Matrix4f(placed);
            if (parent != null) {
                frame.mul(MountChain.frame(def, s.attachments(), s.magnifier(), up));
            }
            if (sd.rail() != null) {
                SemanticInterface r = rig.interfaceById(sd.rail());
                int a = r.require(RigRole.RAIL_START).nodeSlot(), b = r.require(RigRole.RAIL_END).nodeSlot();
                if (parent == null) {
                    frame.transformPosition(palette[a].getTranslation(p));
                    frame.transformPosition(palette[b].getTranslation(q));
                } else {
                    frame.transformPosition(r.require(RigRole.RAIL_START).referenceTransform().getTranslation(p));
                    frame.transformPosition(r.require(RigRole.RAIL_END).referenceTransform().getTranslation(q));
                }
                rails[i * 4] = p.x;
                rails[i * 4 + 1] = p.y;
                rails[i * 4 + 2] = q.x;
                rails[i * 4 + 3] = q.y;
                float t = m != null ? m.notch() * GunDef.Rail.PITCH_MM / Fit.railLengthMm(def, s.attachments(), path) : 0.5F;
                if (path.equals(dragging)) {
                    drawRail(g, path, m, i);
                }
                p.set(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t, 0);
            } else {
                Matrix4f at = parent == null ? SemanticMount.socket(rig, path.getLast().key(), palette, socket)
                        : SemanticMount.socket(rig, path.getLast().key());
                if (at == null) {
                    continue;
                }
                frame.transformPosition(at.getTranslation(p));
            }
            markers[i * 2] = p.x;
            markers[i * 2 + 1] = p.y;
        }
    }

    /** Rail anchor tooltip: slot, fitted, drag hint. */
    private void markerTooltip(GuiGraphics g, ItemStack gun, int mx, int my) {
        List<Slot> hover = pick != null && onPicker(mx, my) || tileAt(mx, my) >= 0 ? null : markerAt(mx, my);
        if (hover == null) {
            return;
        }
        Map<Slot, Mount> tree = Guns.state(gun).attachments();
        Mount m = Tree.mount(tree, hover);
        List<Component> lines = new ArrayList<>();
        lines.add(tabName(hover));
        lines.add(m == null ? Component.translatable("mineassault.attach.empty") : new ItemStack(m.item()).getHoverName());
        if (m != null && Tree.slot(def, tree, hover).rail() != null) {
            lines.add(Component.translatable("mineassault.attach.drag"));
        }
        g.renderComponentTooltip(font, lines, mx, my);
    }

    /** Lens -> eye line + eye dot of every fitted sight, coloured by {@link EyeRelief.Grade}; dragged: + reach limits. */
    private void drawEyes(GuiGraphics g, Matrix4fc placed, GunState s) {
        for (Sights.Sight x : Sights.list(def, s)) {
            EyeRelief e = eyes.stream().anyMatch(o -> o.path.equals(x.path())) ? null : EyeRelief.of(def, s, x);
            if (e == null) {
                continue;
            }
            Matrix4f frame = x.eyeFrame();
            Vector3f forward = frame.transformDirection(new Vector3f(0, 0, -1)).normalize()
                    .div(1000 * def.metresPerUnit());
            Vector3f origin = frame.getTranslation(new Vector3f()).fma(-e.authored(), forward);
            float[] hi = onLine(placed, origin, forward, e.hi()), lo = onLine(placed, origin, forward, e.lo());
            EyeLine line = new EyeLine(x.path(), e, new float[]{hi[0], hi[1], lo[0], lo[1]},
                    onLine(placed, origin, forward, e.lens()), onLine(placed, origin, forward, e.at()));
            eyes.add(line);
            int c = colour(e.grade(e.at()));
            if (x.path().equals(draggingEye)) {
                line(g, hi[0], hi[1] + EYE_PX + 3, lo[0], lo[1] + EYE_PX + 3, 1.5F, 0xFFFFFFFF);
            }
            line(g, line.lens[0], line.lens[1], line.eye[0], line.eye[1], 2, c);
            disc(g, line.eye[0], line.eye[1], EYE_PX + 1, 0xFF000000);
            disc(g, line.eye[0], line.eye[1], EYE_PX, c);
        }
    }

    private float[] onLine(Matrix4fc placed, Vector3f origin, Vector3f forward, float mm) {
        placed.transformPosition(p.set(origin).fma(mm, forward));
        return new float[]{p.x, p.y};
    }

    private static int colour(EyeRelief.Grade grade) {
        return switch (grade) {
            case OPTIMAL -> 0xFF18A8D8;
            case GOOD -> 0xFF40C040;
            case BAD -> 0xFFD02020;
        };
    }

    private static void disc(GuiGraphics g, float x, float y, int r, int argb) {
        int cx = Math.round(x), cy = Math.round(y);
        for (int dy = -r; dy < r; dy++) {
            int w = (int) Math.round(Math.sqrt(r * r - (dy + 0.5) * (dy + 0.5)));
            g.fill(cx - w, cy + dy, cx + w, cy + dy + 1, argb);
        }
    }

    private void eyeTooltip(GuiGraphics g, int mx, int my) {
        EyeLine x = null;
        for (EyeLine o : eyes) {
            x = o.path.equals(draggingEye) ? o : x;
        }
        if (draggingEye == null && pick == null && tileAt(mx, my) < 0 && markerAt(mx, my) == null) {
            x = eyeAt(mx, my);
        }
        if (x == null) {
            return;
        }
        EyeRelief e = x.relief;
        EyeRelief.Grade grade = e.grade(e.at());
        g.renderComponentTooltip(font, List.of(
                Component.translatable("mineassault.attach.eye", Math.round(e.lens() - e.at())),
                Component.translatable("mineassault.attach.eye." + grade.name().toLowerCase(java.util.Locale.ROOT))
                        .withStyle(switch (grade) {
                            case OPTIMAL -> ChatFormatting.AQUA;
                            case GOOD -> ChatFormatting.GREEN;
                            case BAD -> ChatFormatting.RED;
                        }),
                Component.translatable("mineassault.attach.eye_drag")), mx, my);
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

    /** Fitting notches of the dragged mount along its drawn rail ({@code i}: path index): green fits, red refused. */
    private void drawRail(GuiGraphics g, List<Slot> path, Mount m, int i) {
        int n = Fit.railNotches(def, shown.attachments(), path);
        float len = Fit.railLengthMm(def, shown.attachments(), path);
        for (int k = 0; k < n; k++) {
            float t = k * GunDef.Rail.PITCH_MM / len;
            int x = Math.round(rails[i * 4] + (rails[i * 4 + 2] - rails[i * 4]) * t);
            int y = Math.round(rails[i * 4 + 1] + (rails[i * 4 + 3] - rails[i * 4 + 1]) * t);
            boolean fits = Fit.check(def, shown.attachments(), path, m.def(), k, true) == null;
            g.fill(x - 1, y - 1, x + 1, y + 1, fits ? 0xFF40E040 : 0xFFE04040);
        }
    }

    /** Leader lines, anchors, tiles: fitted icon / empty label, badge when the fitted attachment has slots. */
    private void drawTiles(GuiGraphics g, int mx, int my) {
        int hover = tileAt(mx, my);
        for (int i = 0; i < paths.size(); i++) {
            float ax = markers[i * 2], ay = markers[i * 2 + 1];
            if (ax == NO_MARKER) {
                continue;
            }
            int x = tileXY[i * 2], y = tileXY[i * 2 + 1];
            boolean hot = i == hover || i == selected && pick != null;
            line(g, ax, ay, Math.clamp(ax, x, x + TILE), Math.clamp(ay, y, y + TILE), hot ? 1.5F : 1, hot ? PICKED : 0xE0FFFFFF);
        }
        for (int i = 0; i < paths.size(); i++) {
            float ax = markers[i * 2], ay = markers[i * 2 + 1];
            if (ax != NO_MARKER) {
                int x = Math.round(ax), y = Math.round(ay);
                g.fill(x - MARKER - 1, y - MARKER - 1, x + MARKER + 1, y + MARKER + 1, 0xFF000000);
                g.fill(x - MARKER, y - MARKER, x + MARKER, y + MARKER, i == hover || i == selected && pick != null ? PICKED : ANCHOR);
            }
        }
        for (int i = 0; i < paths.size(); i++) {
            int x = tileXY[i * 2], y = tileXY[i * 2 + 1];
            Mount m = Tree.mount(shown.attachments(), paths.get(i));
            int edge = i == selected && pick != null ? PICKED : i == hover ? 0xFFFFFFFF : TILE_EDGE;
            g.fill(x - 1, y - 1, x + TILE + 1, y + TILE + 1, edge);
            g.fill(x, y, x + TILE, y + TILE, TILE_BG);
            if (m == null) {
                g.drawString(font, Component.translatable("mineassault.attach.empty"), x + 3, y + 3, 0xFFD8D8D8, false);
                continue;
            }
            PoseStack ps = g.pose();
            ps.pushPose();
            ps.translate(x + 2, y + 2, 0);
            ps.scale(1.75F, 1.75F, 1);
            g.renderItem(new ItemStack(m.item()), 0, 0);
            ps.popPose();
            if (!m.def().slots().isEmpty()) {
                int bx = x + TILE - 10, by = y + TILE - 10;
                g.fill(bx, by, bx + 9, by + 9, 0xFFD0D0D0);
                g.fill(bx + 4, by + 2, bx + 5, by + 7, 0xFF141B1E);
                g.fill(bx + 2, by + 4, bx + 7, by + 5, 0xFF141B1E);
            }
        }
        if (hover >= 0 && pick == null) {
            Mount m = Tree.mount(shown.attachments(), paths.get(hover));
            g.renderComponentTooltip(font, List.of(tabName(paths.get(hover)),
                    m == null ? Component.translatable("mineassault.attach.empty") : new ItemStack(m.item()).getHoverName(),
                    Component.translatable("mineassault.attach.choose")), mx, my);
        }
    }

    /** {@code w} px line, GUI space. */
    private static void line(GuiGraphics g, float x0, float y0, float x1, float y1, float w, int argb) {
        float dx = x1 - x0, dy = y1 - y0, len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1e-3F) {
            return;
        }
        float nx = -dy / len * w / 2, ny = dx / len * w / 2;
        Matrix4f m = g.pose().last().pose();
        VertexConsumer v = g.bufferSource().getBuffer(RenderType.gui());
        v.addVertex(m, x0 + nx, y0 + ny, 0).setColor(argb);
        v.addVertex(m, x0 - nx, y0 - ny, 0).setColor(argb);
        v.addVertex(m, x1 - nx, y1 - ny, 0).setColor(argb);
        v.addVertex(m, x1 + nx, y1 + ny, 0).setColor(argb);
        v.addVertex(m, x1 + nx, y1 + ny, 0).setColor(argb);
        v.addVertex(m, x1 - nx, y1 - ny, 0).setColor(argb);
        v.addVertex(m, x0 - nx, y0 - ny, 0).setColor(argb);
        v.addVertex(m, x0 + nx, y0 + ny, 0).setColor(argb);
    }

    private void drawPanel(GuiGraphics g, ItemStack gun) {
        Component name = gun.getHoverName();
        int w = Math.max(font.width(name), font.width(status)) + 8;
        g.fill(EDGE, EDGE, EDGE + w, EDGE + PANEL_H, 0xC0101418);
        g.drawString(font, name, EDGE + 4, EDGE + 4, 0xFFE8E8E8, false);
        g.drawString(font, status, EDGE + 4, EDGE + 15, 0xFFFFD060, false);
    }

    private void drawPicker(GuiGraphics g, int mx, int my) {
        if (pick == null) {
            return;
        }
        int x0 = pick[0], y0 = pick[1], cols = pick[2];
        int rows = Math.max(1, (entries.size() + cols - 1) / cols);
        int w = Math.max(cols * CELL, font.width(tabName(paths.get(selected))));
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        g.fill(x0 - 5, y0 - 17, x0 + w + 5, y0 + rows * CELL + 5, TILE_EDGE);
        g.fill(x0 - 4, y0 - 16, x0 + w + 4, y0 + rows * CELL + 4, 0xF0101418);
        g.drawString(font, tabName(paths.get(selected)), x0, y0 - 12, 0xFFE8E8E8, false);
        if (entries.isEmpty()) {
            g.drawString(font, Component.translatable("mineassault.attach.none"), x0, y0 + 6, 0xFFA0A0A0, false);
            g.pose().popPose();
            return;
        }
        int hover = entryAt(mx, my);
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            int x = x0 + (i % cols) * CELL, y = y0 + (i / cols) * CELL;
            int frame = e.fitted ? 0xFF40C040 : i == hover ? 0xFFFFFFFF : 0xFF505050;
            g.fill(x, y, x + CELL - 1, y + CELL - 1, frame);
            g.fill(x + 1, y + 1, x + CELL - 2, y + CELL - 2, e.inv == -2 && !e.fitted ? 0xFF201818 : 0xFF2A2A2A);
            g.renderItem(e.stack, x + 1, y + 1);
        }
        g.pose().popPose();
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
