package com.wf.mineassault.anim.debug;

import com.mojang.blaze3d.platform.InputConstants;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.anim.HoldEdits;
import com.wf.mineassault.gun.client.GunKeys;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.GunModels;
import com.wf.mineassault.view.NodePoints;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

/**
 * Hold editor (dev tool): move / rotate / scale any node of the held gun's model live ({@link HoldEdits}). The game
 * keeps running behind the panels, so the first-person gun, its hands and the node points can be watched while editing.
 * Left: node list (hand anchors, trigger, slide highlighted; edited nodes marked). Right: the selected node's
 * translation (model units, parent space), rotation (degrees about its own axes) and scale as sliders, +/- steps and
 * typed values. Ctrl+Z / Ctrl+Y undo, Save writes {@code config/mineassault/hold_edits.json} (also on close).
 */
public final class HoldEditorScreen extends Screen {
    static final KeyMapping OPEN = new KeyMapping("key.mineassault.hold_editor",
            net.neoforged.neoforge.client.settings.KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_RIGHT_BRACKET, "key.categories.mineassault");

    private static final int PANEL = 0xC0101418, ACCENT = 0xFFE8B04A, DIM = 0xFF8A94A0, EDITED = 0xFF6FD66F;
    private static final float[] STEP = {0.2F, 1F, 5F};
    private static final String[] STEP_NAME = {"fine", "normal", "coarse"};

    private final GunDef def;
    private final ResourceLocation gun;
    private final NodeTable table;
    private final Deque<Map<String, HoldEdits.NodeEdit>> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final List<Row> rows = new ArrayList<>();
    private String selected;
    /** Scope the edit rows write to: "" = every pose, "hold" = idle hold only, else one clip's action key. */
    private String scope = "";
    private Button scopeButton;
    private int stepIdx = 1;
    private NodeList list;
    private EditBox filter;
    private Button stepButton, pointsButton;
    private String status = "";
    private int leftW, rightX, rightW, hipY;
    private GunAction previewAction;
    private boolean loop;
    private Button loopButton, pauseButton;
    private Row timeRow;
    private int cueY;
    private final List<AbstractWidget> cueButtons = new ArrayList<>();

    public HoldEditorScreen(GunDef def) {
        super(Component.literal("Hold editor"));
        this.def = def;
        this.gun = def.id();
        this.table = GunModels.skeleton(def.display().model()).layout().nodeTable();
        this.selected = roleNode(RigRole.GRIP_RIGHT);
        if (selected == null) {
            selected = table.nodeName(0);
        }
    }

    public static void open(GunDef def) {
        try {
            Minecraft.getInstance().setScreen(new HoldEditorScreen(def));
        } catch (RuntimeException e) {
            Minecraft.getInstance().gui.getChat().addMessage(Component.literal("hold editor: " + e));
        }
    }

    private String roleNode(RigRole role) {
        try {
            var n = def.semanticRig().get(role);
            return n == null ? null : n.gltfNodeName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- layout -------------------------------------------------------------------------------------------------

    @Override
    protected void init() {
        rows.clear();
        leftW = Mth.clamp(width / 5, 110, 150);
        rightW = Mth.clamp(width / 3, 190, 230);
        rightX = width - rightW - 4;

        filter = new EditBox(font, 8, 22, leftW - 8, 12, Component.literal("filter"));
        filter.setHint(Component.literal("filter nodes").withStyle(s -> s.withColor(DIM & 0xFFFFFF)));
        filter.setResponder(t -> list.refilter(t));
        addRenderableWidget(filter);
        list = new NodeList(8, 38, leftW - 8, height - 38 - 10);
        addRenderableWidget(list);

        int y = 22;
        int bw = (rightW - 8) / 3;
        addRenderableWidget(roleButton("R grip", RigRole.GRIP_RIGHT, rightX + 4, y, bw));
        addRenderableWidget(roleButton("L grip", RigRole.GRIP_LEFT, rightX + 4 + bw, y, bw));
        addRenderableWidget(roleButton("Trigger", RigRole.TRIGGER, rightX + 4 + 2 * bw, y, bw));
        y += 18;
        addRenderableWidget(roleButton("Muzzle", RigRole.MUZZLE, rightX + 4, y, bw));
        addRenderableWidget(roleButton("Root", RigRole.ROOT, rightX + 4 + bw, y, bw));
        stepButton = addRenderableWidget(Button.builder(Component.literal("Step: normal"), b -> {
            stepIdx = (stepIdx + 1) % STEP.length;
            b.setMessage(Component.literal("Step: " + STEP_NAME[stepIdx]));
        }).bounds(rightX + 4 + 2 * bw, y, bw, 16).tooltip(Tooltip.create(Component.literal("Size of the +/- buttons and the mouse wheel"))).build());
        y += 18;
        addRenderableWidget(roleButton("Mag seat", RigRole.MAG_SOCKET, rightX + 4, y, bw));
        addRenderableWidget(roleButton("Mag drop", RigRole.MAG_DROP, rightX + 4 + bw, y, bw));
        addRenderableWidget(roleButton("Slide", RigRole.SLIDE, rightX + 4 + 2 * bw, y, bw));
        y += 18;
        scopeButton = addRenderableWidget(Button.builder(Component.literal("Scope: " + scopeName(scope)), b -> {
            int i = java.util.Arrays.asList(SCOPES).indexOf(scope);
            setScope(SCOPES[(i + 1) % SCOPES.length]);
        }).bounds(rightX + 4, y, rightW - 8, 16).tooltip(Tooltip.create(Component.literal(
                "Which poses the edit below applies to. Hold only = while no clip plays; a clip name = only while that clip plays; "
                        + "All = everything (the grips are shared, so an All edit moves the hold and every clip)."))).build());

        y += 26;
        // translation (model units), rotation (deg), scale
        String[] ax = {"X", "Y", "Z"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            rows.add(addRow("T" + ax[i], y, -8, 8, 0.05F, 3, () -> t(k), v -> setT(k, v)));
            y += 20;
        }
        y += 4;
        for (int i = 0; i < 3; i++) {
            final int k = i;
            rows.add(addRow("R" + ax[i], y, -180, 180, 0.5F, 1, () -> r(k), v -> setR(k, v)));
            y += 20;
        }
        y += 4;
        rows.add(addRow("Sc", y, 0.25F, 3F, 0.01F, 3, () -> peek().scale, v -> edit(e -> e.scale = v)));
        y += 22;
        // hip offset (view mm: +x right, +y up, +z back), the gun + arms against the camera; capped at +-100 mm
        hipY = y;
        y += 12;
        for (int i = 0; i < 3; i++) {
            final int k = i;
            rows.add(addRow("H" + ax[i].toLowerCase(Locale.ROOT), y, -100, 100, 1F, 1, () -> hip(k), v -> setHip(k, v)));
            y += 20;
        }
        y += 6;

        int half = (rightW - 12) / 2;
        int x0 = rightX + 4, x1 = x0 + half + 4;
        addRenderableWidget(small("Undo", x0, y, half, b -> undo()));
        addRenderableWidget(small("Redo", x1, y, half, b -> redo()));
        y += 18;
        addRenderableWidget(small("Reset node", x0, y, half, b -> { push(); HoldEdits.replace(gun, without(key())); sync(); }));
        addRenderableWidget(small("Reset all", x1, y, half, b -> { push(); HoldEdits.replace(gun, null); com.wf.mineassault.view.PoseOverrides.set(gun, null); sync(); }));
        y += 18;
        addRenderableWidget(small("Save", x0, y, half, b -> save()));
        addRenderableWidget(small("Copy JSON", x1, y, half, b -> {
            Minecraft.getInstance().keyboardHandler.setClipboard(HoldEdits.json(gun));
            status = "copied";
        }));
        y += 18;
        pointsButton = addRenderableWidget(small(NodePoints.enabled() ? "Points: on" : "Points: off", x0, y, half, b -> {
            NodePoints.set(!NodePoints.enabled());
            b.setMessage(Component.literal(NodePoints.enabled() ? "Points: on" : "Points: off"));
        }));
        addRenderableWidget(small("Close", x1, y, half, b -> onClose()));
        y += 22;
        // preview: the clips themselves, whatever the gun's ammo (the reload / mag-check keys need a spare magazine / do nothing)
        addRenderableWidget(small("Draw", x0, y, half, b -> preview(GunAction.DRAW)));
        addRenderableWidget(small("Reload", x1, y, half, b -> preview(GunAction.RELOAD_TACTICAL)));
        y += 18;
        addRenderableWidget(small("Reload (empty)", x0, y, half, b -> preview(GunAction.RELOAD_EMPTY)));
        addRenderableWidget(small("Inspect", x1, y, half, b -> preview(GunAction.INSPECT)));
        y += 18;
        addRenderableWidget(small("Unload", x0, y, half, b -> preview(GunAction.UNLOAD)));
        loopButton = addRenderableWidget(small("Loop: off", x1, y, half, b -> {
            loop = !loop;
            b.setMessage(Component.literal(loop ? "Loop: on" : "Loop: off"));
        }));
        y += 22;
        timeRow = addRow("t", y, 0, Math.max(0.1F, LocalGun.previewLength()), 0.0333F, 2, LocalGun::previewTime, v -> {
            LocalGun.previewHold(true);
            LocalGun.previewSeek(v);
        });
        timeRow.undoable = false;
        y += 20;
        int third = (rightW - 12) / 3;
        pauseButton = addRenderableWidget(small("Pause", x0, y, third, b -> LocalGun.previewHold(!LocalGun.previewHeld())));
        addRenderableWidget(small("< frame", x0 + third + 2, y, third, b -> stepFrame(-1)));
        addRenderableWidget(small("frame >", x0 + 2 * third + 4, y, third, b -> stepFrame(1)));
        y += 18;
        addRenderableWidget(small("Mag-in frame", x0, y, half, b -> frame(GunAction.RELOAD_TACTICAL, RigRole.MAG_SOCKET, 0.55F,
                "magin", "mag_in", "magazine_in", "insert", "seat")));
        addRenderableWidget(small("Mag-out frame", x1, y, half, b -> frame(GunAction.RELOAD_TACTICAL, RigRole.MAG_DROP, 0.25F,
                "magout", "mag_out", "magazine_out", "eject", "remove", "drop")));
        y += 18;
        cueY = y;
        rebuildCues();
        sync();
    }

    private void preview(GunAction a) {
        previewAction = a;
        LocalGun.previewHold(false);
        LocalGun.preview(a);
        if (!scope.isEmpty()) {
            setScope(a.key());
        }
        rebuildCues();
        status = "playing " + a.key();
    }

    @Override
    public void tick() {
        super.tick();
        if (loop && previewAction != null && !LocalGun.previewHeld() && !LocalGun.previewBusy()) {
            LocalGun.preview(previewAction);
            rebuildCues();
        }
        timeRow.max = Math.max(0.1F, LocalGun.previewLength());
        if (!LocalGun.previewHeld() && !timeRow.box.isFocused()) {
            timeRow.refresh();
        } else {
            timeRow.slider.sync();
        }
        pauseButton.setMessage(Component.literal(LocalGun.previewHeld() ? "Play" : "Pause"));
    }

    private void stepFrame(int dir) {
        LocalGun.previewHold(true);
        LocalGun.previewSeek(LocalGun.previewTime() + dir * 0.0333F * STEP[stepIdx]);
        timeRow.refresh();
    }

    /** A named moment of the previewed clip: the gun def's sound cues of the action (mag out, mag in, slide ...). */
    private record Cue(String label, float t) { }

    private List<Cue> cues(GunAction a) {
        List<Cue> out = new ArrayList<>();
        def.sounds().forEach((key, spec) -> {
            if (!key.startsWith(a.key() + ".") || spec.delay() < 0) {
                return;
            }
            String path = spec.event().getPath();
            String name = path.substring(path.lastIndexOf('/') + 1);
            out.add(new Cue(name.length() > 14 ? name.substring(name.length() - 14) : name, spec.delay()));
        });
        out.sort(java.util.Comparator.comparingDouble(Cue::t));
        // a clip plays several cues at the same instant: keep the first of each (time, label)
        List<Cue> dedup = new ArrayList<>();
        for (Cue c : out) {
            if (dedup.stream().noneMatch(d -> d.label().equals(c.label()) && Math.abs(d.t() - c.t()) < 0.01F)) {
                dedup.add(c);
            }
        }
        return dedup;
    }

    private void rebuildCues() {
        cueButtons.forEach(this::removeWidget);
        cueButtons.clear();
        if (previewAction == null) {
            return;
        }
        List<Cue> cues = cues(previewAction);
        int perRow = 3, w = (rightW - 12) / perRow;
        for (int i = 0; i < Math.min(cues.size(), 9); i++) {
            Cue c = cues.get(i);
            Button b = small(c.label(), rightX + 4 + (i % perRow) * (w + 2), cueY + (i / perRow) * 18, w, bb -> {
                LocalGun.previewHold(true);
                LocalGun.previewSeek(c.t());
                timeRow.refresh();
                status = String.format(Locale.ROOT, "%s at %.2f s", c.label(), c.t());
            });
            cueButtons.add(addRenderableWidget(b));
        }
    }

    /** Play {@code a}, park it at the cue matching one of {@code needles} (else {@code fallback} of its length) and select {@code node}. */
    private void frame(GunAction a, RigRole role, float fallback, String... needles) {
        previewAction = a;
        LocalGun.preview(a);
        if (!scope.isEmpty()) {
            setScope(a.key());
        }
        float len = LocalGun.previewLength();
        float at = fallback * len;
        String found = "";
        for (Cue c : cues(a)) {
            String l = c.label().toLowerCase(Locale.ROOT);
            if (java.util.Arrays.stream(needles).anyMatch(l::contains)) {
                at = c.t();
                found = c.label();
                break;
            }
        }
        LocalGun.previewHold(true);
        LocalGun.previewSeek(at);
        String node = roleNode(role);
        if (node != null) {
            select(node);
        }
        rebuildCues();
        timeRow.refresh();
        status = String.format(Locale.ROOT, "%s frame: %s at %.2f s", a.key(), found.isEmpty() ? "guess" : found, at);
    }

    private Button small(String text, int x, int y, int w, Button.OnPress press) {
        return Button.builder(Component.literal(text), press).bounds(x, y, w, 16).build();
    }

    private Button roleButton(String text, RigRole role, int x, int y, int w) {
        String node = roleNode(role);
        Button b = small(text, x, y, w, btn -> select(node));
        b.active = node != null;
        if (node != null) {
            b.setTooltip(Tooltip.create(Component.literal(node)));
        }
        return b;
    }

    private Row addRow(String label, int y, float min, float max, float base, int decimals, Supplier<Float> get,
                       Consumer<Float> set) {
        Row r = new Row(label, y, min, max, base, decimals, get, set);
        addRenderableWidget(r.slider);
        addRenderableWidget(r.box);
        addRenderableWidget(r.minus);
        addRenderableWidget(r.plus);
        return r;
    }

    // ---- state --------------------------------------------------------------------------------------------------

    private String key() {
        return scope.isEmpty() ? selected : selected + "@" + scope;
    }

    private static final String[] SCOPES = {"", "hold", "reloadTactical", "reloadEmpty", "draw", "inspect", "unload"};

    private static String scopeName(String sc) {
        return sc.isEmpty() ? "All poses" : sc.equals("hold") ? "Hold only" : sc + " only";
    }

    private void setScope(String sc) {
        scope = sc;
        if (scopeButton != null) {
            scopeButton.setMessage(Component.literal("Scope: " + scopeName(sc)));
        }
        sync();
    }

    private HoldEdits.NodeEdit peek() {
        return HoldEdits.peek(gun, key());
    }

    private float t(int k) {
        HoldEdits.NodeEdit e = peek();
        return k == 0 ? e.tx : k == 1 ? e.ty : e.tz;
    }

    private float r(int k) {
        HoldEdits.NodeEdit e = peek();
        return k == 0 ? e.rx : k == 1 ? e.ry : e.rz;
    }

    private void setT(int k, float v) {
        edit(e -> { if (k == 0) e.tx = v; else if (k == 1) e.ty = v; else e.tz = v; });
    }

    private void setR(int k, float v) {
        edit(e -> { if (k == 0) e.rx = v; else if (k == 1) e.ry = v; else e.rz = v; });
    }

    private float hip(int k) {
        return com.wf.mineassault.view.PoseOverrides.effective(def).hipOffset().get(k) * 1000F;
    }

    private void setHip(int k, float mm) {
        org.joml.Vector3f o = new org.joml.Vector3f(com.wf.mineassault.view.PoseOverrides.effective(def).hipOffset());
        o.setComponent(k, mm / 1000F);
        com.wf.mineassault.view.PoseOverrides.set(gun, o);
    }

    private void edit(Consumer<HoldEdits.NodeEdit> f) {
        f.accept(HoldEdits.edit(gun, key()));
        HoldEdits.changed();
    }

    private Map<String, HoldEdits.NodeEdit> without(String node) {
        Map<String, HoldEdits.NodeEdit> m = HoldEdits.snapshot(gun);
        m.remove(node);
        return m;
    }

    private void push() {
        undo.push(HoldEdits.snapshot(gun));
        if (undo.size() > 200) {
            undo.removeLast();
        }
        redo.clear();
    }

    private void undo() {
        if (!undo.isEmpty()) {
            redo.push(HoldEdits.snapshot(gun));
            HoldEdits.replace(gun, undo.pop());
            sync();
        }
    }

    private void redo() {
        if (!redo.isEmpty()) {
            undo.push(HoldEdits.snapshot(gun));
            HoldEdits.replace(gun, redo.pop());
            sync();
        }
    }

    private void select(String node) {
        selected = node;
        sync();
    }

    private void sync() {
        rows.forEach(Row::refresh);
    }

    private void save() {
        try {
            HoldEdits.save();
            status = "saved " + HoldEdits.file().getFileName();
        } catch (IOException e) {
            status = "save failed: " + e.getMessage();
        }
    }

    // ---- screen -------------------------------------------------------------------------------------------------

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        // the world and the first-person gun stay visible: only the side panels are drawn
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        g.fill(4, 4, leftW + 4, height - 4, PANEL);
        g.fill(rightX, 4, rightX + rightW, height - 4, PANEL);
        g.drawString(font, "Nodes  (" + list.count() + ")", 8, 10, ACCENT, false);
        g.drawString(font, gun.getPath(), rightX + 4, 8, ACCENT, false);
        super.render(g, mx, my, pt);
        for (Row r : rows) {
            g.drawString(font, r.label, rightX + 5, r.y + 4, DIM, false);
        }
        g.drawString(font, selected == null ? "" : font.plainSubstrByWidth(selected + (scope.isEmpty() ? "" : "  [" + scopeName(scope) + "]"), rightW - 8), rightX + 5,
                rows.isEmpty() ? 60 : rows.get(0).y - 12, 0xFFFFFFFF, false);
        g.drawString(font, "Hip offset (mm)", rightX + 5, hipY, ACCENT, false);
        g.drawString(font, status, rightX + 4, height - 14, DIM, false);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if ((mods & GLFW.GLFW_MOD_CONTROL) != 0 && !(getFocused() instanceof EditBox)) {
            if (key == GLFW.GLFW_KEY_Z) { undo(); return true; }
            if (key == GLFW.GLFW_KEY_Y) { redo(); return true; }
            if (key == GLFW.GLFW_KEY_S) { save(); return true; }
        }
        if (OPEN.matches(key, scan) && !(getFocused() instanceof EditBox)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void removed() {
        LocalGun.previewClockReset();
        save();
    }

    // ---- widgets ------------------------------------------------------------------------------------------------

    /** One value: label, slider, typed value, +/-. */
    private final class Row {
        final String label;
        final int y;
        final float min, base;
        float max;
        boolean undoable = true;
        final int decimals;
        final Supplier<Float> get;
        final Consumer<Float> set;
        final Slider slider;
        final EditBox box;
        final Button minus, plus;
        private boolean busy;

        Row(String label, int y, float min, float max, float base, int decimals, Supplier<Float> get, Consumer<Float> set) {
            this.label = label; this.y = y; this.min = min; this.max = max; this.base = base;
            this.decimals = decimals; this.get = get; this.set = set;
            int x = rightX + 22;
            slider = new Slider(x, y, rightW - 22 - 4 - 40 - 28, 16, this);
            box = new EditBox(font, x + slider.getWidth() + 2, y, 38, 16, Component.literal(label));
            box.setMaxLength(9);
            box.setResponder(txt -> {
                if (busy) return;
                try {
                    float v = Float.parseFloat(txt.trim());
                    if (v != get.get()) { if (undoable) push(); set.accept(v); slider.sync(); }
                } catch (NumberFormatException ignored) {
                    // half-typed value
                }
            });
            minus = Button.builder(Component.literal("-"), b -> bump(-1)).bounds(x + slider.getWidth() + 42, y, 12, 16).build();
            plus = Button.builder(Component.literal("+"), b -> bump(1)).bounds(x + slider.getWidth() + 54, y, 12, 16).build();
        }

        void bump(int dir) {
            if (undoable) push();
            set.accept(get.get() + dir * base * STEP[stepIdx]);
            refresh();
        }

        void refresh() {
            busy = true;
            box.setValue(String.format(Locale.ROOT, "%." + decimals + "f", get.get()));
            busy = false;
            slider.sync();
        }
    }

    private final class Slider extends AbstractWidget {
        private final Row row;
        private float frac;

        Slider(int x, int y, int w, int h, Row row) {
            super(x, y, w, h, Component.empty());
            this.row = row;
        }

        void sync() {
            frac = Mth.clamp((row.get.get() - row.min) / (row.max - row.min), 0, 1);
        }

        private void drag(double mx) {
            frac = Mth.clamp((float) ((mx - getX() - 2) / (getWidth() - 4)), 0, 1);
            row.set.accept(row.min + frac * (row.max - row.min));
            row.busy = true;
            row.box.setValue(String.format(Locale.ROOT, "%." + row.decimals + "f", row.get.get()));
            row.busy = false;
        }

        @Override
        public void onClick(double mx, double my) {
            if (row.undoable) push();
            drag(mx);
        }

        @Override
        protected void onDrag(double mx, double my, double dx, double dy) {
            drag(mx);
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            if (!isMouseOver(mx, my)) return false;
            if (row.undoable) push();
            row.set.accept(row.get.get() + (float) Math.signum(sy) * row.base * STEP[stepIdx]);
            row.refresh();
            return true;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            g.fill(getX(), getY() + 6, getX() + getWidth(), getY() + 10, 0xFF2A323A);
            int mid = getX() + (int) ((0 - row.min) / (row.max - row.min) * getWidth());
            if (row.min < 0) g.fill(mid, getY() + 3, mid + 1, getY() + 13, 0xFF5A6672);
            int hx = getX() + 2 + (int) (frac * (getWidth() - 4));
            g.fill(hx - 2, getY() + 2, hx + 2, getY() + 14, isHovered ? 0xFFFFFFFF : ACCENT);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput out) {
        }
    }

    private final class NodeList extends AbstractWidget {
        private static final int ITEM = 11;
        private final List<String> all = new ArrayList<>();
        private List<String> shown = new ArrayList<>();
        private int scroll;

        NodeList(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty());
            for (int i = 0; i < table.nodeCount(); i++) {
                String n = table.nodeName(i);
                if (n != null && !n.isEmpty()) all.add(n);
            }
            all.sort((a, b) -> Integer.compare(rank(a), rank(b)) != 0 ? Integer.compare(rank(a), rank(b)) : a.compareTo(b));
            refilter("");
        }

        private int rank(String n) {
            return n.equals(roleNode(RigRole.GRIP_RIGHT)) || n.equals(roleNode(RigRole.GRIP_LEFT))
                    || n.equals(roleNode(RigRole.TRIGGER)) ? 0 : n.startsWith("ma_") ? 1 : 2;
        }

        int count() {
            return shown.size();
        }

        void refilter(String f) {
            String q = f.toLowerCase(Locale.ROOT);
            shown = new ArrayList<>(all.stream().filter(n -> n.toLowerCase(Locale.ROOT).contains(q)).toList());
            scroll = 0;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            int rowsVisible = getHeight() / ITEM;
            scroll = Mth.clamp(scroll, 0, Math.max(0, shown.size() - rowsVisible));
            Map<String, HoldEdits.NodeEdit> edits = HoldEdits.of(gun);
            for (int i = 0; i < rowsVisible && scroll + i < shown.size(); i++) {
                String n = shown.get(scroll + i);
                int y = getY() + i * ITEM;
                boolean sel = n.equals(selected);
                if (sel) g.fill(getX() - 1, y - 1, getX() + getWidth(), y + ITEM - 1, 0x80E8B04A);
                else if (mx >= getX() && mx < getX() + getWidth() && my >= y && my < y + ITEM) g.fill(getX() - 1, y - 1, getX() + getWidth(), y + ITEM - 1, 0x30FFFFFF);
                boolean edited = edits != null && edits.entrySet().stream().anyMatch(en -> HoldEdits.node(en.getKey()).equals(n) && !en.getValue().identity());
                int color = edited ? EDITED : rank(n) == 0 ? ACCENT : rank(n) == 1 ? 0xFF9CC4E8 : 0xFFD0D6DC;
                g.drawString(font, (edited ? "• " : "") + font.plainSubstrByWidth(n, getWidth() - 12), getX() + 1, y + 1, color, false);
            }
        }

        @Override
        public void onClick(double mx, double my) {
            int i = scroll + (int) ((my - getY()) / ITEM);
            if (i >= 0 && i < shown.size()) select(shown.get(i));
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            if (!isMouseOver(mx, my)) return false;
            scroll -= (int) Math.signum(sy) * 3;
            return true;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput out) {
        }
    }
}
