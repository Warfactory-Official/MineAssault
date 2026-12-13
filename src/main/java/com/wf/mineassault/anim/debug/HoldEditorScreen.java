package com.wf.mineassault.anim.debug;

import com.mojang.blaze3d.platform.InputConstants;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.HoldEdits;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.GunModels;
import com.wf.mineassault.view.NodePoints;
import com.wf.mineassault.view.PoseOverrides;
import imgui.ImGui;
import imgui.ImVec2;
import imgui.flag.ImGuiCond;
import imgui.flag.ImGuiTreeNodeFlags;
import imgui.type.ImString;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/**
 * Hold editor (dev tool): move / rotate / scale any node of the held gun's model live ({@link HoldEdits}), in a Dear
 * ImGui panel layout drawn over the game (the world and first-person gun stay visible). Besides the value fields the
 * anchors can be dragged in the view itself ({@link HoldGizmo}): hand grips, trigger, slide, mag points show as dots
 * on the gun; drag one to move it (hold X / Y / Z to lock to a parent axis, Shift for fine). Edits are scoped (all
 * poses, idle hold only, or one clip), undoable with a clickable history, comparable against the unedited gun, and can be
 * copied to other guns. Save writes {@code config/mineassault/hold_edits.json} (also on close).
 */
public final class HoldEditorScreen extends Screen {
    static final KeyMapping OPEN = new KeyMapping("key.mineassault.hold_editor",
            net.neoforged.neoforge.client.settings.KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_RIGHT_BRACKET, "key.categories.mineassault");

    private static final String[] SCOPES = {"", "hold", "reloadTactical", "reloadEmpty", "draw", "inspect", "unload"};
    private static final String[] SCOPE_NAMES = {"All poses", "Hold only", "reloadTactical only", "reloadEmpty only", "draw only",
            "inspect only", "unload only"};
    private static final float[] STEP = {0.2F, 1F, 5F};
    private static final String[] STEP_NAME = {"fine", "normal", "coarse"};
    private static final int ACCENT = 0xFF4AB0E8, WHITE = 0xFFFFFFFF, EDITED = 0xFF6FD66F, SHADOW = 0xC0000000;

    private final GunDef def;
    private final ResourceLocation gun;
    private final NodeTable table;
    private final List<String> nodeNames = new ArrayList<>();
    private final ImString filter = new ImString(64), copyFilter = new ImString(64), markName = new ImString(24);
    private final List<Snap> history = new ArrayList<>();
    private int cursor;
    private String selected;
    private int scope;
    private int stepIdx = 1;
    private GunAction previewAction;
    private boolean loop;
    private boolean showOriginal;
    private boolean markersOn = true;
    private String status = "";
    private final float[] timeBuf = new float[1];
    private final Map<GunAction, List<Mark>> marks = new HashMap<>();
    private int copyTarget;
    private List<GunDef> copyCandidates = List.of();
    /** In-view drag state: the node being dragged, last mouse position (window px), and whether anything moved. */
    private String dragNode;
    private double lastX, lastY;
    private boolean dragMoved;

    private record Snap(String label, Map<String, HoldEdits.NodeEdit> edits) { }

    private record Mark(String label, float t) { }

    public HoldEditorScreen(GunDef def) {
        super(Component.literal("Hold editor"));
        this.def = def;
        this.gun = def.id();
        this.table = GunModels.skeleton(def.display().model()).layout().nodeTable();
        for (int i = 0; i < table.nodeCount(); i++) {
            nodeNames.add(table.nodeName(i));
        }
        this.selected = roleNode(RigRole.GRIP_RIGHT);
        if (selected == null) {
            selected = table.nodeName(0);
        }
        history.add(new Snap("opened", HoldEdits.snapshot(gun)));
    }

    public static void open(GunDef def) {
        if (!ImGuiHost.ready()) {
            Minecraft.getInstance().gui.getChat().addMessage(Component.literal("hold editor: ImGui unavailable: " + ImGuiHost.failure));
            return;
        }
        try {
            Minecraft.getInstance().setScreen(new HoldEditorScreen(def));
        } catch (RuntimeException e) {
            Minecraft.getInstance().gui.getChat().addMessage(Component.literal("hold editor: " + e));
        }
    }

    @Override
    protected void init() {
        HoldGizmo.enable(true);
        HoldGizmo.select(selected);
    }

    @Override
    public void removed() {
        HoldGizmo.enable(false);
        HoldEdits.bypass(false);
        HoldEdits.capture(false);
        ImGuiHost.release();
        LocalGun.previewHold(false);
        save();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        // the world and the first-person gun stay visible
    }

    // ---- state --------------------------------------------------------------------------------------------------

    private String roleNode(RigRole role) {
        try {
            var n = def.semanticRig().get(role);
            return n == null ? null : n.gltfNodeName();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String key() {
        return scope == 0 ? selected : selected + "@" + SCOPES[scope];
    }

    private void select(String node) {
        if (node != null && !node.equals(selected)) {
            selected = node;
            HoldGizmo.select(node);
        }
    }

    private void setScope(String name) {
        scope = Math.max(0, Arrays.asList(SCOPES).indexOf(name));
    }

    /** Records the current edits as a history step, dropping any redo tail. */
    private void commit(String label) {
        while (history.size() > cursor + 1) {
            history.remove(history.size() - 1);
        }
        history.add(new Snap(label, HoldEdits.snapshot(gun)));
        if (history.size() > 300) {
            history.remove(0);
        }
        cursor = history.size() - 1;
    }

    private void jump(int i) {
        cursor = Math.max(0, Math.min(history.size() - 1, i));
        HoldEdits.replace(gun, history.get(cursor).edits());
    }

    private boolean edited(String node) {
        Map<String, HoldEdits.NodeEdit> m = HoldEdits.of(gun);
        return m != null && m.entrySet().stream().anyMatch(en -> HoldEdits.node(en.getKey()).equals(node) && !en.getValue().identity());
    }

    private void save() {
        try {
            HoldEdits.save();
            status = "saved " + HoldEdits.file().getFileName();
        } catch (IOException e) {
            status = "save failed: " + e.getMessage();
        }
    }

    // ---- preview clock ------------------------------------------------------------------------------------------

    private void preview(GunAction a) {
        previewAction = a;
        LocalGun.previewHold(false);
        LocalGun.preview(a);
        if (scope != 0) {
            setScope(a.key());
        }
        status = "playing " + a.key();
    }

    private void seek(float t, String why) {
        LocalGun.previewHold(true);
        LocalGun.previewSeek(t);
        status = String.format(Locale.ROOT, "%s at %.2f s", why, t);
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
            out.add(new Cue(name, spec.delay()));
        });
        out.sort(Comparator.comparingDouble(Cue::t));
        List<Cue> dedup = new ArrayList<>();
        for (Cue c : out) {
            if (dedup.stream().noneMatch(d -> d.label().equals(c.label()) && Math.abs(d.t() - c.t()) < 0.01F)) {
                dedup.add(c);
            }
        }
        return dedup;
    }

    /** Play {@code a}, park it at the cue matching one of {@code needles} (else {@code fallback} of its length) and select {@code role}'s node. */
    private void frame(GunAction a, RigRole role, float fallback, String... needles) {
        previewAction = a;
        LocalGun.preview(a);
        if (scope != 0) {
            setScope(a.key());
        }
        float at = fallback * LocalGun.previewLength();
        String found = "guess";
        for (Cue c : cues(a)) {
            String l = c.label().toLowerCase(Locale.ROOT);
            if (Arrays.stream(needles).anyMatch(l::contains)) {
                at = c.t();
                found = c.label();
                break;
            }
        }
        select(roleNode(role));
        seek(at, a.key() + " frame: " + found);
    }

    @Override
    public void tick() {
        super.tick();
        if (loop && previewAction != null && !LocalGun.previewHeld() && !LocalGun.previewBusy()) {
            LocalGun.preview(previewAction);
        }
    }

    // ---- ImGui --------------------------------------------------------------------------------------------------

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        ImGuiHost.begin();
        try {
            ui();
        } finally {
            ImGuiHost.end();
        }
    }

    private void ui() {
        float u = ImGui.getFontSize() / 13F;
        ImGui.setNextWindowPos(12 * u, 12 * u, ImGuiCond.FirstUseEver);
        ImGui.setNextWindowSize(260 * u, 700 * u, ImGuiCond.FirstUseEver);
        if (ImGui.begin("Nodes - " + gun.getPath() + "###nodes")) {
            nodePanel();
        }
        ImGui.end();

        ImGui.setNextWindowPos(ImGui.getIO().getDisplaySizeX() - 380 * u, 12 * u, ImGuiCond.FirstUseEver);
        ImGui.setNextWindowSize(366 * u, 800 * u, ImGuiCond.FirstUseEver);
        if (ImGui.begin("Hold editor###edit")) {
            editPanel(u);
        }
        ImGui.end();

        ImGui.setNextWindowPos(ImGui.getIO().getDisplaySizeX() / 2F - 220 * u, ImGui.getIO().getDisplaySizeY() - 150 * u, ImGuiCond.FirstUseEver);
        ImGui.setNextWindowSize(440 * u, 138 * u, ImGuiCond.FirstUseEver);
        if (ImGui.begin("Preview###preview")) {
            previewPanel();
        }
        ImGui.end();

        overlay();
    }

    private void nodePanel() {
        ImGui.setNextItemWidth(-1);
        ImGui.inputTextWithHint("##filter", "filter nodes", filter);
        String f = filter.get().toLowerCase(Locale.ROOT);
        if (ImGui.beginChild("##list", 0, -ImGui.getFrameHeightWithSpacing(), true)) {
            for (String n : nodeNames) {
                if (!f.isEmpty() && !n.toLowerCase(Locale.ROOT).contains(f)) {
                    continue;
                }
                boolean ed = edited(n);
                if (ed) {
                    ImGui.pushStyleColor(imgui.flag.ImGuiCol.Text, EDITED);
                }
                if (ImGui.selectable((ed ? "* " : "") + n, n.equals(selected))) {
                    select(n);
                }
                if (ed) {
                    ImGui.popStyleColor();
                }
            }
        }
        ImGui.endChild();
        ImGui.textDisabled(nodeNames.size() + " nodes, * = edited");
    }

    private void roleButton(String text, RigRole role) {
        String node = roleNode(role);
        ImGui.beginDisabled(node == null);
        if (ImGui.button(text) && node != null) {
            select(node);
        }
        if (node != null && ImGui.isItemHovered()) {
            ImGui.setTooltip(node);
        }
        ImGui.endDisabled();
        ImGui.sameLine();
    }

    private void editPanel(float u) {
        ImGui.textColored(ACCENT, selected);
        if (ImGui.collapsingHeader("Anchors", ImGuiTreeNodeFlags.DefaultOpen)) {
            roleButton("Right grip", RigRole.GRIP_RIGHT);
            roleButton("Left grip", RigRole.GRIP_LEFT);
            roleButton("Trigger", RigRole.TRIGGER);
            ImGui.newLine();
            roleButton("Muzzle", RigRole.MUZZLE);
            roleButton("Slide", RigRole.SLIDE);
            roleButton("Mag seat", RigRole.MAG_SOCKET);
            roleButton("Mag drop", RigRole.MAG_DROP);
            roleButton("Root", RigRole.ROOT);
            ImGui.newLine();
            if (ImGui.checkbox("Dots on gun (drag to move)", markersOn)) {
                markersOn = !markersOn;
            }
        }
        if (ImGui.collapsingHeader("Edit", ImGuiTreeNodeFlags.DefaultOpen)) {
            ImGui.setNextItemWidth(-1);
            if (ImGui.beginCombo("##scope", SCOPE_NAMES[scope])) {
                for (int i = 0; i < SCOPES.length; i++) {
                    if (ImGui.selectable(SCOPE_NAMES[i], i == scope)) {
                        scope = i;
                    }
                }
                ImGui.endCombo();
            }
            if (ImGui.isItemHovered()) {
                ImGui.setTooltip("Which poses the edit applies to. Hold only = while no clip plays; a clip = only while it plays;\n"
                        + "All = everything (the grips are shared, so an All edit moves the hold and every clip).");
            }
            ImGui.text("step");
            ImGui.sameLine();
            for (int i = 0; i < STEP.length; i++) {
                if (ImGui.radioButton(STEP_NAME[i], stepIdx == i)) {
                    stepIdx = i;
                }
                ImGui.sameLine();
            }
            ImGui.newLine();
            HoldEdits.NodeEdit e = HoldEdits.peek(gun, key());
            String[] ax = {"X", "Y", "Z"};
            float[] t = {e.tx, e.ty, e.tz}, r = {e.rx, e.ry, e.rz};
            ImGui.textDisabled("translate (model units, parent space)");
            for (int i = 0; i < 3; i++) {
                field("T" + ax[i], t, i, 0.0025F * STEP[stepIdx], "%.3f", false);
            }
            ImGui.textDisabled("rotate (degrees about the node's own axes)");
            for (int i = 0; i < 3; i++) {
                field("R" + ax[i], r, i, 0.25F * STEP[stepIdx], "%.1f", false);
            }
            float[] sc = {e.scale};
            ImGui.textDisabled("scale");
            field("S", sc, 0, 0.002F * STEP[stepIdx], "%.3f", true);
            if (selected.contains("grip")) {
                ImGui.pushStyleColor(imgui.flag.ImGuiCol.Text, 0xFF5AC8FF);
                ImGui.textWrapped("Grip edits move the hold. Clips that key the hands themselves (draw, inspect, sprint, some reloads)"
                        + " still pull to the model's own grip until the edit is baked into the pack (apply_hold.py).");
                ImGui.popStyleColor();
            }
            float[] pv = {e.px, e.py, e.pz};
            if (scope == 0) {
                ImGui.textDisabled("pivot (node units): what a turn swings about");
                for (int i = 0; i < 3; i++) {
                    field("P" + ax[i], pv, i, 0.005F * STEP[stepIdx], "%.3f", false);
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip("A part whose clip turns it about the wrong point (flies off in a reload) needs its pivot on the part.\n"
                            + "Set it here to see it live; Copy bake command gives the model fix that ships.");
                }
                if (ImGui.smallButton("Copy bake command")) {
                    Minecraft.getInstance().keyboardHandler.setClipboard(String.format(Locale.ROOT,
                            "python3 tools/glb_pivot.py gun_%s.glb \"%s\" %.3f,%.3f,%.3f", gun.getPath().replaceFirst("^gun_", ""),
                            HoldEdits.node(key()), pv[0], pv[1], pv[2]));
                    status = "copied the glb_pivot command";
                }
            }
            if (!sameEdit(e, t, r, sc[0], pv)) {
                HoldEdits.NodeEdit w = HoldEdits.edit(gun, key());
                w.tx = t[0]; w.ty = t[1]; w.tz = t[2];
                w.rx = r[0]; w.ry = r[1]; w.rz = r[2];
                w.scale = sc[0];
                w.px = pv[0]; w.py = pv[1]; w.pz = pv[2];
                HoldEdits.changed();
            }
            if (fieldDone) {
                fieldDone = false;
                commit("edit " + key());
            }
        }
        if (ImGui.collapsingHeader("Hip offset (mm, whole gun)")) {
            Vector3f o = new Vector3f(PoseOverrides.effective(def).hipOffset());
            float[] h = {o.x * 1000F, o.y * 1000F, o.z * 1000F};
            String[] ax = {"hx", "hy", "hz"};
            boolean changed = false;
            for (int i = 0; i < 3; i++) {
                ImGui.setNextItemWidth(-ImGui.calcTextSize("hx").x - 12);
                float[] v = {h[i]};
                if (ImGui.dragFloat("##" + ax[i], v, 0.1F * STEP[stepIdx], -100F, 100F, "%.1f")) {
                    h[i] = v[0];
                    changed = true;
                }
                ImGui.sameLine();
                ImGui.text(ax[i]);
            }
            if (changed) {
                PoseOverrides.set(gun, new Vector3f(h[0], h[1], h[2]).div(1000F));
            }
        }
        if (ImGui.collapsingHeader("Compare and history", ImGuiTreeNodeFlags.DefaultOpen)) {
            if (ImGui.checkbox("Show original (A/B)", showOriginal)) {
                showOriginal = !showOriginal;
                HoldEdits.bypass(showOriginal);
            }
            ImGui.sameLine();
            ImGui.textDisabled("(Tab)");
            ImGui.beginDisabled(cursor == 0);
            if (ImGui.button("Undo")) {
                jump(cursor - 1);
            }
            ImGui.endDisabled();
            ImGui.sameLine();
            ImGui.beginDisabled(cursor >= history.size() - 1);
            if (ImGui.button("Redo")) {
                jump(cursor + 1);
            }
            ImGui.endDisabled();
            ImGui.sameLine();
            if (ImGui.button("Reset node")) {
                Map<String, HoldEdits.NodeEdit> m = HoldEdits.snapshot(gun);
                m.remove(key());
                HoldEdits.replace(gun, m);
                commit("reset " + key());
            }
            ImGui.sameLine();
            if (ImGui.button("Reset all")) {
                HoldEdits.replace(gun, null);
                PoseOverrides.set(gun, null);
                commit("reset all");
            }
            if (ImGui.beginChild("##hist", 0, 110 * u, true)) {
                for (int i = history.size() - 1; i >= 0; i--) {
                    if (ImGui.selectable(i + "  " + history.get(i).label(), i == cursor)) {
                        jump(i);
                    }
                }
            }
            ImGui.endChild();
        }
        if (ImGui.collapsingHeader("Clip motion (retarget view)")) {
            motionPanel();
        }
        if (ImGui.collapsingHeader("Reference gun")) {
            referencePanel();
        }
        if (ImGui.collapsingHeader("Copy to other guns")) {
            copyPanel();
        }
        if (ImGui.button("Save")) {
            save();
        }
        ImGui.sameLine();
        if (ImGui.button("Copy JSON")) {
            Minecraft.getInstance().keyboardHandler.setClipboard(HoldEdits.json(gun));
            status = "copied";
        }
        ImGui.sameLine();
        if (ImGui.button(NodePoints.enabled() ? "Points: on" : "Points: off")) {
            NodePoints.set(!NodePoints.enabled());
        }
        ImGui.sameLine();
        if (ImGui.button("Close")) {
            onClose();
        }
        ImGui.separator();
        ImGui.textDisabled(status);
    }

    private static boolean sameEdit(HoldEdits.NodeEdit e, float[] t, float[] r, float s, float[] p) {
        return e.tx == t[0] && e.ty == t[1] && e.tz == t[2] && e.rx == r[0] && e.ry == r[1] && e.rz == r[2] && e.scale == s
                && e.px == p[0] && e.py == p[1] && e.pz == p[2];
    }

    /** One drag field + a 0 / 1 reset button; a finished change becomes a history step. */
    private void field(String label, float[] v, int i, float speed, String fmt, boolean isScale) {
        float[] one = {v[i]};
        ImGui.setNextItemWidth(-ImGui.calcTextSize("reset").x - 30);
        if (ImGui.dragFloat("##" + label, one, speed, 0, 0, fmt)) {
            v[i] = one[0];
        }
        if (ImGui.isItemDeactivatedAfterEdit()) {
            fieldDone = true;
        }
        ImGui.sameLine();
        if (ImGui.smallButton("reset##" + label)) {
            v[i] = isScale ? 1F : 0F;
            fieldDone = true;
        }
        ImGui.sameLine();
        ImGui.text(label);
    }

    /** A field edit finished this frame: becomes a history step once editPanel has stored the value. */
    private boolean fieldDone;
    private boolean showReference = true;
    private static final int GHOST = 0xFFE6D23C;

    /**
     * What the playing clip does to each node, against the idle pose: the donor clip's own motion, before any edit.
     * Retargeted clips turn parts about their node origin; a part that turns a lot while its node sits at 0 flies off.
     */
    private void motionPanel() {
        if (ImGui.checkbox("Measure while a clip plays", measuring)) {
            measuring = !measuring;
            HoldEdits.capture(measuring);
        }
        ImGui.sameLine();
        ImGui.textDisabled(LocalGun.previewBusy() ? "(playing)" : "(play a clip above)");
        if (!measuring) {
            return;
        }
        var moves = HoldEdits.moves(gun);
        ImGui.textDisabled("node                         move mm    turn");
        int n = 0;
        for (HoldEdits.Move m : moves) {
            if (n++ >= 12) {
                break;
            }
            boolean sus = m.suspect();
            if (sus) {
                ImGui.pushStyleColor(imgui.flag.ImGuiCol.Text, 0xFF5A5AFF);
            }
            if (ImGui.selectable(String.format(Locale.ROOT, "%-26s %6.0f  %5.0f deg%s", m.node(), m.dist() * HoldEdits.MM_PER_UNIT.apply(def),
                    m.turnDeg(), sus ? "  swings about origin?" : ""), m.node().equals(selected))) {
                select(m.node());
            }
            if (sus) {
                ImGui.popStyleColor();
            }
        }
        if (moves.isEmpty()) {
            ImGui.textDisabled("no node moves right now");
        }
        ImGui.textWrapped("Red = turns a lot with its node at the model origin: the clip swings it around the wrong point."
                + " Select it, set its pivot in Edit (scope All), then Copy bake command.");
    }

    private boolean measuring;

    private void referencePanel() {
        HoldGizmo g = HoldGizmo.INSTANCE;
        if (ImGui.button("Use this gun as reference")) {
            status = g.captureReference(gun.getPath()) ? "reference = " + gun.getPath() : "nothing to capture yet";
            showReference = true;
        }
        ImGui.sameLine();
        ImGui.beginDisabled(g.referenceGun() == null);
        if (ImGui.button("Clear##ref")) {
            g.clearReference();
        }
        ImGui.endDisabled();
        if (g.referenceGun() == null) {
            ImGui.textWrapped("Hold the gun you want to match (a Glock for a pistol), open the editor and press the button: its anchors stay"
                    + " on screen as teal dots and a barrel line. Switch to the gun you are fixing and line it up.");
            return;
        }
        if (ImGui.checkbox("Show reference (" + g.referenceGun() + ")", showReference)) {
            showReference = !showReference;
        }
        ImGui.textDisabled("Compare at hip idle (no ADS, no clip). Held gun minus reference, mm:");
        g.referenceDelta().forEach((k, d) -> ImGui.text(String.format(Locale.ROOT, "%-9s  x %+6.0f   y %+6.0f   z %+6.0f", k, d[0], d[1], d[2])));
    }

    private void previewPanel() {
        if (ImGui.button("Draw")) {
            preview(GunAction.DRAW);
        }
        ImGui.sameLine();
        if (ImGui.button("Reload")) {
            preview(GunAction.RELOAD_TACTICAL);
        }
        ImGui.sameLine();
        if (ImGui.button("Reload (empty)")) {
            preview(GunAction.RELOAD_EMPTY);
        }
        ImGui.sameLine();
        if (ImGui.button("Inspect")) {
            preview(GunAction.INSPECT);
        }
        ImGui.sameLine();
        if (ImGui.button("Unload")) {
            preview(GunAction.UNLOAD);
        }
        ImGui.sameLine();
        if (ImGui.checkbox("Loop", loop)) {
            loop = !loop;
        }
        boolean held = LocalGun.previewHeld();
        if (ImGui.button(held ? "Play" : "Pause")) {
            LocalGun.previewHold(!held);
        }
        ImGui.sameLine();
        if (ImGui.button("< frame")) {
            seek(LocalGun.previewTime() - 0.0333F * STEP[stepIdx], "frame");
        }
        ImGui.sameLine();
        if (ImGui.button("frame >")) {
            seek(LocalGun.previewTime() + 0.0333F * STEP[stepIdx], "frame");
        }
        ImGui.sameLine();
        if (ImGui.button("Mag-in frame")) {
            frame(GunAction.RELOAD_TACTICAL, RigRole.MAG_SOCKET, 0.55F, "magin", "mag_in", "magazine_in", "insert", "seat");
        }
        ImGui.sameLine();
        if (ImGui.button("Mag-out frame")) {
            frame(GunAction.RELOAD_TACTICAL, RigRole.MAG_DROP, 0.25F, "magout", "mag_out", "magazine_out", "eject", "remove", "drop");
        }
        timeBuf[0] = LocalGun.previewTime();
        ImGui.setNextItemWidth(-1);
        if (ImGui.sliderFloat("##t", timeBuf, 0, Math.max(0.1F, LocalGun.previewLength()), "%.2f s")) {
            seek(timeBuf[0], "t");
        }
        if (previewAction != null) {
            List<Cue> cues = cues(previewAction);
            for (int i = 0; i < cues.size(); i++) {
                Cue c = cues.get(i);
                if (ImGui.smallButton(c.label() + "##cue" + i)) {
                    seek(c.t(), c.label());
                }
                if (ImGui.isItemHovered()) {
                    ImGui.setTooltip(String.format(Locale.ROOT, "%.2f s", c.t()));
                }
                ImGui.sameLine();
            }
            ImGui.newLine();
            List<Mark> ms = marks.computeIfAbsent(previewAction, a -> new ArrayList<>());
            ImGui.setNextItemWidth(90);
            ImGui.inputText("##mark", markName);
            ImGui.sameLine();
            if (ImGui.smallButton("Mark here")) {
                String n = markName.get().isBlank() ? "mark " + (ms.size() + 1) : markName.get();
                ms.add(new Mark(n, LocalGun.previewTime()));
                markName.set("");
            }
            ImGui.sameLine();
            for (int i = 0; i < ms.size(); i++) {
                Mark m = ms.get(i);
                if (ImGui.smallButton(m.label() + "##mk" + i)) {
                    seek(m.t(), m.label());
                }
                if (ImGui.isItemHovered() && ImGui.isMouseClicked(1)) {
                    ms.remove(i);
                    break;
                }
                ImGui.sameLine();
            }
            ImGui.newLine();
        }
    }

    private void copyPanel() {
        if (copyCandidates.isEmpty() || ImGui.button("Refresh list")) {
            copyCandidates = new ArrayList<>(MineAssault.content().guns().values());
            copyCandidates.removeIf(d -> d.id().equals(gun));
            copyCandidates.sort(Comparator.comparing(d -> d.id().toString()));
        }
        ImGui.setNextItemWidth(-1);
        ImGui.inputTextWithHint("##cf", "filter target guns", copyFilter);
        String cf = copyFilter.get().toLowerCase(Locale.ROOT);
        List<GunDef> shown = copyCandidates.stream().filter(d -> cf.isEmpty() || d.id().getPath().toLowerCase(Locale.ROOT).contains(cf)).toList();
        copyTarget = Math.min(copyTarget, Math.max(0, shown.size() - 1));
        ImGui.setNextItemWidth(-1);
        if (ImGui.beginCombo("##ct", shown.isEmpty() ? "-" : shown.get(copyTarget).id().getPath())) {
            for (int i = 0; i < shown.size(); i++) {
                if (ImGui.selectable(shown.get(i).id().getPath(), i == copyTarget)) {
                    copyTarget = i;
                }
            }
            ImGui.endCombo();
        }
        ImGui.beginDisabled(shown.isEmpty());
        if (ImGui.button("Copy to this gun")) {
            status = copyTo(shown.get(copyTarget));
        }
        ImGui.endDisabled();
        ImGui.sameLine();
        ImGui.beginDisabled(cf.isEmpty() || shown.isEmpty());
        if (ImGui.button("Copy to all " + shown.size() + " shown")) {
            int n = 0;
            for (GunDef d : shown) {
                if (!copyTo(d).startsWith("nothing")) {
                    n++;
                }
            }
            status = "copied to " + n + " of " + shown.size() + " guns";
        }
        ImGui.endDisabled();
        ImGui.textDisabled("Copies edits whose node exists on the target, and the hip offset. Not undoable: overwrites.");
    }

    private String copyTo(GunDef target) {
        NodeTable tt = GunModels.skeleton(target.display().model()).layout().nodeTable();
        Map<String, HoldEdits.NodeEdit> out = new java.util.LinkedHashMap<>(HoldEdits.snapshot(target.id()));
        int n = 0;
        for (Map.Entry<String, HoldEdits.NodeEdit> en : HoldEdits.snapshot(gun).entrySet()) {
            if (tt.slotOfName(HoldEdits.node(en.getKey())) >= 0) {
                out.put(en.getKey(), en.getValue());
                n++;
            }
        }
        PoseOverrides.set(target.id(), new Vector3f(PoseOverrides.effective(def).hipOffset()));
        if (n == 0) {
            return "nothing copied to " + target.id().getPath() + " (no shared nodes)";
        }
        HoldEdits.replace(target.id(), out);
        return "copied " + n + " edits to " + target.id().getPath();
    }

    // ---- in-view dots and dragging ------------------------------------------------------------------------------

    private void overlay() {
        var dl = ImGui.getBackgroundDrawList();
        float rad = Math.max(5F, ImGui.getFontSize() * 0.45F);
        if (showReference) {
            List<HoldGizmo.Marker> ref = HoldGizmo.INSTANCE.referenceMarkers();
            HoldGizmo.Marker mz = null, br = null;
            for (HoldGizmo.Marker m : ref) {
                dl.addCircleFilled(m.x(), m.y(), rad * 0.8F, GHOST, 16);
                dl.addCircle(m.x(), m.y(), rad * 0.8F + 1, SHADOW, 16, 2F);
                dl.addText(m.x() + rad + 3, m.y() + 2, SHADOW, m.label());
                dl.addText(m.x() + rad + 2, m.y() + 1, GHOST, m.label());
                mz = "muzzle".equals(m.label()) ? m : mz;
                br = "breech".equals(m.label()) ? m : br;
            }
            if (mz != null && br != null) {
                dl.addLine(br.x(), br.y(), mz.x(), mz.y(), GHOST, 3F); // the reference's barrel line
            }
        }
        if (!markersOn) {
            return;
        }
        float[] sel = HoldGizmo.INSTANCE.origin(selected);
        for (HoldGizmo.Marker m : HoldGizmo.INSTANCE.markers()) {
            boolean s = m.node().equals(selected);
            dl.addCircleFilled(m.x(), m.y(), rad, s ? ACCENT : (edited(m.node()) ? EDITED : 0xFFE0E0E0), 16);
            dl.addCircle(m.x(), m.y(), rad + 1, SHADOW, 16, 2F);
            dl.addText(m.x() + rad + 3, m.y() - rad, SHADOW, m.label());
            dl.addText(m.x() + rad + 2, m.y() - rad - 1, WHITE, m.label());
        }
        if (sel != null) {
            dl.addCircle(sel[0], sel[1], rad + 4, ACCENT, 24, 2F);
        }
    }

    private double[] windowMouse() {
        var mh = Minecraft.getInstance().mouseHandler;
        var w = Minecraft.getInstance().getWindow();
        return new double[]{mh.xpos() * w.getWidth() / (double) w.getScreenWidth(), mh.ypos() * w.getHeight() / (double) w.getScreenHeight()};
    }

    private String pick(double x, double y) {
        float reach = Math.max(14F, ImGui.getFontSize() * 1.1F);
        String best = null;
        float bd = reach * reach;
        float[] sel = HoldGizmo.INSTANCE.origin(selected);
        if (sel != null) {
            float d = (float) ((sel[0] - x) * (sel[0] - x) + (sel[1] - y) * (sel[1] - y));
            if (d < bd) {
                bd = d;
                best = selected;
            }
        }
        for (HoldGizmo.Marker m : HoldGizmo.INSTANCE.markers()) {
            float d = (float) ((m.x() - x) * (m.x() - x) + (m.y() - y) * (m.y() - y));
            if (d < bd) {
                bd = d;
                best = m.node();
            }
        }
        return best;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        ImGuiHost.button(button, true);
        if (button == 0 && markersOn && !ImGuiHost.wantsMouse()) {
            double[] p = windowMouse();
            String hit = pick(p[0], p[1]);
            if (hit != null) {
                select(hit);
                dragNode = hit;
                lastX = p[0];
                lastY = p[1];
                dragMoved = false;
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        ImGuiHost.button(button, false);
        if (button == 0 && dragNode != null) {
            if (dragMoved) {
                commit("drag " + dragNode);
            }
            dragNode = null;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (dragNode == null || button != 0) {
            return true;
        }
        double[] p = windowMouse();
        double ddx = p[0] - lastX, ddy = p[1] - lastY;
        lastX = p[0];
        lastY = p[1];
        var win = Minecraft.getInstance().getWindow().getWindow();
        int axis = InputConstants.isKeyDown(win, GLFW.GLFW_KEY_X) ? 0 : InputConstants.isKeyDown(win, GLFW.GLFW_KEY_Y) ? 1
                : InputConstants.isKeyDown(win, GLFW.GLFW_KEY_Z) ? 2 : -1;
        boolean fine = InputConstants.isKeyDown(win, GLFW.GLFW_KEY_LEFT_SHIFT);
        float[] d = HoldGizmo.INSTANCE.solve(dragNode, (float) ddx, (float) ddy, axis);
        if (d != null) {
            float k = fine ? 0.2F : 1F;
            HoldEdits.NodeEdit e = HoldEdits.edit(gun, scope == 0 ? dragNode : dragNode + "@" + SCOPES[scope]);
            e.tx += d[0] * k;
            e.ty += d[1] * k;
            e.tz += d[2] * k;
            HoldEdits.changed();
            dragMoved = true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        ImGuiHost.scroll(sx, sy);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        ImGuiHost.key(key, true);
        boolean text = ImGuiHost.wantsText();
        if (!text) {
            boolean ctrl = (mods & GLFW.GLFW_MOD_CONTROL) != 0;
            if (ctrl && key == GLFW.GLFW_KEY_Z) {
                jump(cursor + ((mods & GLFW.GLFW_MOD_SHIFT) != 0 ? 1 : -1));
                return true;
            }
            if (ctrl && key == GLFW.GLFW_KEY_Y) {
                jump(cursor + 1);
                return true;
            }
            if (ctrl && key == GLFW.GLFW_KEY_S) {
                save();
                return true;
            }
            if (key == GLFW.GLFW_KEY_TAB) {
                showOriginal = !showOriginal;
                HoldEdits.bypass(showOriginal);
                return true;
            }
            if (key == GLFW.GLFW_KEY_SPACE) {
                LocalGun.previewHold(!LocalGun.previewHeld());
                return true;
            }
            if (OPEN.matches(key, scan) || key == GLFW.GLFW_KEY_ESCAPE) {
                onClose();
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        ImGuiHost.key(key, false);
        return true;
    }

    @Override
    public boolean charTyped(char c, int mods) {
        ImGuiHost.chars(c);
        return true;
    }
}
