package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.ui.Canvas;
import com.wf.mineassault.pack.RigNode;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.wflib.ui.api.Binder;
import com.wf.wflib.ui.api.UiEval;
import com.wf.wflib.ui.api.Widget;
import com.wf.wflib.ui.api.WidgetDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.*;

import java.lang.Math;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** First-person node origin overlay, projected through the same hand matrix used to draw each model. */
public final class NodePoints implements ViewObserver {
    public static final NodePoints INSTANCE = new NodePoints();

    private record Point(float x, float y, String name, int color, boolean label) {
    }
    private record Axis(float x0, float y0, float x1, float y1, String name, int color) {
    }

    private final List<Point> POINTS = new ArrayList<>();
    private final List<Axis> AXES = new ArrayList<>();
    private final Matrix4f BASE = new Matrix4f();
    private static final Vector4f CLIP = new Vector4f();
    private final Vector3f POSITION = new Vector3f();
    private final Vector3f PIXEL = new Vector3f();
    private String pose = "";
    private String pocketLine = "", pivotLine = "";
    private int totalNodes;
    private int visibleNodes;
    private static Boolean override;

    private NodePoints() {
    }

    public static boolean enabled() {
        return override != null ? override : ClientConfig.DEBUG_NODES.get();
    }

    public static boolean set(boolean value) {
        override = value;
        return value;
    }

    @Override
    public void frameBegin() {
        POINTS.clear();
        AXES.clear();
        pose = "";
        pocketLine = pivotLine = "";
        totalNodes = 0;
        visibleNodes = 0;
    }

    /** Attach screen frame: the GUI-placed gun reports through {@link #nodes}, {@link #drawScreen} draws it. */
    public void screenBegin() {
        frameBegin();
        pose = "attach screen";
    }

    public void drawScreen(GuiGraphics g) {
        Canvas c = Canvas.shared().begin(g);
        render(c);
        c.end();
    }

    @Override
    public void pose(boolean pistol, String contact, Vector3fc pocket, Vector3fc pivot, Vector3fc butt,
                     Matrix4fc viewToPose, Matrix4fc drawnViewToPose) {
        if (!enabled()) {
            return;
        }
        pose = pistol ? "pistol contact=" + contact : "shoulder";
        pocketLine = String.format(Locale.ROOT, "pocket (%.2f, %.2f, %.2f) m",
                pocket.x(), pocket.y(), pocket.z());
        pivotLine = String.format(Locale.ROOT, "pivot (%.2f, %.2f, %.2f) butt (%.2f, %.2f, %.2f) m",
                pivot.x(), pivot.y(), pivot.z(), butt.x(), butt.y(), butt.z());
        projection(viewToPose);
        point("pocket", pocket, 0xFFFF72D2, true);
        projection(drawnViewToPose);
        point("hip pivot", pivot, 0xFFFF50CB, true);
        point("butt", butt, 0xFFFFAA33, true);
    }

    @Override
    public void nodes(String prefix, NodeTable table, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!enabled() || pose.isEmpty()) {
            return;
        }
        capture(prefix, table, palette, modelToPose);
        captureSemantic(prefix, rig, palette, modelToPose);
    }

    private void capture(String prefix, NodeTable table, Matrix4f[] palette, Matrix4fc modelToPose) {
        projection(modelToPose);
        point(prefix + ":model_origin", new Vector3f(), 0xFFFFFFFF, true);
        totalNodes += table.nodeCount();
        for (int i = 0; i < table.nodeCount(); i++) {
            palette[i].getTranslation(POSITION);
            int before = POINTS.size();
            point(prefix + ":" + table.nodeName(i), POSITION, 0xFF80A8FF, false);
            if (POINTS.size() != before) {
                visibleNodes++;
            }
        }
    }

    private void captureSemantic(String prefix, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
        projection(modelToPose);
        rig.roles().forEach((role, node) -> semanticPoint(prefix, role.key(), node, palette));
        for (SemanticInterface semanticInterface : rig.interfaces().values()) {
            for (var entry : semanticInterface.nodes().entrySet()) {
                semanticPoint(prefix, semanticInterface.id() + "." + entry.getKey().key(), entry.getValue(), palette);
            }
            if (semanticInterface.nodes().containsKey(RigRole.RAIL_START)) {
                addAxis(prefix + ":rail:" + semanticInterface.id(),
                        semanticInterface.require(RigRole.RAIL_START), semanticInterface.require(RigRole.RAIL_END),
                        palette, 0xFFFFD44A);
            }
            if (semanticInterface.nodes().containsKey(RigRole.SIGHT_EYE)) {
                addAxis(prefix + ":optic:" + semanticInterface.id(),
                        semanticInterface.require(RigRole.SIGHT_EYE), semanticInterface.require(RigRole.SIGHT_LENS),
                        palette, 0xFF4AFFFF);
            }
        }
        if (rig.has(RigRole.BREECH) && rig.has(RigRole.MUZZLE)) {
            addAxis(prefix + ":bore", rig.require(RigRole.BREECH), rig.require(RigRole.MUZZLE),
                    palette, 0xFFFF8033);
        }
        if (rig.has(RigRole.SIGHT_REAR) && rig.has(RigRole.SIGHT_FRONT)) {
            addAxis(prefix + ":sight_axis", rig.require(RigRole.SIGHT_REAR), rig.require(RigRole.SIGHT_FRONT),
                    palette, 0xFF4AFFFF);
        }
    }

    @Override
    public void handTargets(Matrix4f[] palette, Matrix4fc modelToPose, int right, int left) {
        if (!enabled() || pose.isEmpty()) return;
        projection(modelToPose);
        if (right >= 0) point("hand_target:right", palette[right].getTranslation(POSITION), 0xFFFF50CB, true);
        if (left >= 0) point("hand_target:left", palette[left].getTranslation(POSITION), 0xFFFF50CB, true);
    }

    /** Arm skeleton over the rendered meshes: body/shoulder -> elbow -> gun or motion palm. */
    @Override
    public void armBones(Matrix4fc modelToPose, Vector3fc rightShoulder, Vector3fc rightElbow,
                         Vector3fc rightPalm, Vector3fc leftShoulder, Vector3fc leftElbow,
                         Vector3fc leftPalm) {
        if (!enabled() || pose.isEmpty()) return;
        projection(modelToPose);
        armBone("right", rightShoulder, rightElbow, rightPalm, 0xFFFFB72B);
        armBone("left", leftShoulder, leftElbow, leftPalm, 0xFF52E8FF);
    }

    private void armBone(String side, Vector3fc shoulder, Vector3fc elbow, Vector3fc palm, int color) {
        point("arm:" + side + ":shoulder", shoulder, color, true);
        point("arm:" + side + ":elbow", elbow, color, true);
        point("arm:" + side + ":palm", palm, color, true);
        addLine("arm:" + side + ":upper", shoulder, elbow, color);
        addLine("arm:" + side + ":lower", elbow, palm, color);
    }

    private void addLine(String name, Vector3fc start, Vector3fc end, int color) {
        var window = Minecraft.getInstance().getWindow();
        Vector3f screenStart = new Vector3f(), screenEnd = new Vector3f();
        if (project(BASE, start, window.getWidth(), window.getHeight(), screenStart)
                && project(BASE, end, window.getWidth(), window.getHeight(), screenEnd)) {
            AXES.add(new Axis(screenStart.x, screenStart.y, screenEnd.x, screenEnd.y, name, color));
        }
    }

    private void semanticPoint(String prefix, String label, RigNode node, Matrix4f[] palette) {
        int slot = node.nodeSlot();
        if (slot < 0 || slot >= palette.length) return;
        palette[slot].getTranslation(POSITION);
        point(prefix + ":" + label + " [node " + slot + ": " + node.gltfNodeName() + "]", POSITION,
                roleColor(node.role()), true);
    }

    private static int roleColor(RigRole role) {
        return switch (role) {
            case SIGHT_REAR, SIGHT_FRONT, SIGHT_EYE, SIGHT_LENS -> 0xFF4AFFFF;
            case GRIP_RIGHT, GRIP_LEFT, GRAB, PUMP_GRAB, CHARGING_GRAB, BOLT_GRAB, COVER_GRAB, CHAMBER_GRAB, MAG_RELEASE_GRAB, FORWARD_ASSIST_GRAB, BUTT, CHEEK -> 0xFFFF50CB;
            case MUZZLE, BREECH, EJECT -> 0xFFFF8033;
            default -> 0xFFFFD44A;
        };
    }

    private void addAxis(String name, RigNode from, RigNode to, Matrix4f[] palette, int color) {
        int fromSlot = from.nodeSlot(), toSlot = to.nodeSlot();
        if (fromSlot < 0 || fromSlot >= palette.length || toSlot < 0 || toSlot >= palette.length) return;
        Vector3f start = palette[fromSlot].getTranslation(new Vector3f());
        Vector3f end = palette[toSlot].getTranslation(new Vector3f());
        var window = Minecraft.getInstance().getWindow();
        Vector3f screenStart = new Vector3f(), screenEnd = new Vector3f();
        if (project(BASE, start, window.getWidth(), window.getHeight(), screenStart)
                && project(BASE, end, window.getWidth(), window.getHeight(), screenEnd)) {
            AXES.add(new Axis(screenStart.x, screenStart.y, screenEnd.x, screenEnd.y, name, color));
        }
    }

    public static Matrix4f viewProjection(Matrix4f out) {
        return out.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix());
    }

    private void projection(Matrix4fc modelToPose) {
        viewProjection(BASE).mul(modelToPose);
    }

    private void point(String name, Vector3fc position, int color, boolean label) {
        var window = Minecraft.getInstance().getWindow();
        if (!project(BASE, position, window.getWidth(), window.getHeight(), PIXEL)) {
            return;
        }
        POINTS.add(new Point(PIXEL.x, PIXEL.y, name, color, label));
    }

    /** Model point through the hand projection into window pixels; false when behind or outside the view. */
    static boolean project(Matrix4fc clipFromModel, Vector3fc position, int width, int height, Vector3f out) {
        clipFromModel.transform(CLIP.set(position, 1));
        if (!(CLIP.w > 1e-5F)) return false;
        float x = CLIP.x / CLIP.w, y = CLIP.y / CLIP.w, z = CLIP.z / CLIP.w;
        if (Math.abs(x) > 1.1F || Math.abs(y) > 1.1F || Math.abs(z) > 1.1F) return false;
        out.set((x + 1) * width / 2, (1 - y) * height / 2, z);
        return true;
    }

    @Override
    public void overlays(Consumer<WidgetDef> out) {
        out.accept(new Overlay());
    }

    /** Debug node overlay ({@code ClientConfig.DEBUG_NODES} / {@code /ma nodes}); allocates while on. */
    private record Overlay() implements WidgetDef {
        @Override
        public Widget create(Binder binder) {
            return new Widget() {
                @Override
                public void measure(UiEval ev) {
                }

                @Override
                public void draw(UiEval ev, float x, float y, float w, float h) {
                    INSTANCE.render(ev.canvas);
                }
            };
        }
    }

    private void render(Canvas g) {
        Minecraft mc = Minecraft.getInstance();
        if (!enabled() || pose.isEmpty()) {
            return;
        }
        var win = mc.getWindow();
        float sx = win.getGuiScaledWidth() / (float) win.getWidth();
        float sy = win.getGuiScaledHeight() / (float) win.getHeight();
        String header = pose + " | nodes " + visibleNodes + "/" + totalNodes + " visible | semantic axes "
                + AXES.size();
        Point nearest = null;
        float near = Float.POSITIVE_INFINITY;
        for (Point p : POINTS) {
            float dx = p.x - win.getWidth() / 2F, dy = p.y - win.getHeight() / 2F;
            float d = dx * dx + dy * dy;
            if (d < near) {
                near = d;
                nearest = p;
            }
        }
        for (Axis axis : AXES) {
            drawLine(g, axis, sx, sy);
        }
        String nearestLine = nearest == null ? "nearest centre: none"
                : "nearest centre: " + nearest.name + " (" + Math.round(Math.sqrt(near)) + " px)";
        int width = Math.max(Math.max(mc.font.width(header), mc.font.width(nearestLine)),
                Math.max(mc.font.width(pocketLine), mc.font.width(pivotLine)));
        g.fill(2, 2, Math.min(win.getGuiScaledWidth() - 2, width + 8), 45, 0xB0000000);
        g.text(header, 4, 4, 0xFFFFFFFF, true);
        g.text(pocketLine, 4, 14, 0xFFFFFFFF, true);
        g.text(pivotLine, 4, 24, 0xFFFFFFFF, true);
        g.text(nearestLine, 4, 34, 0xFF80A8FF, true);
        for (Point p : POINTS) {
            int x = Math.round(p.x * sx), y = Math.round(p.y * sy);
            g.fill(x - 2, y, x + 3, y + 1, p.color);
            g.fill(x, y - 2, x + 1, y + 3, p.color);
            if (p.label) {
                g.text(p.name, x + 4, y - 4, p.color, true);
            }
        }
    }

    private static void drawLine(Canvas graphics, Axis axis, float sx, float sy) {
        int x0 = Math.round(axis.x0 * sx), y0 = Math.round(axis.y0 * sy);
        int x1 = Math.round(axis.x1 * sx), y1 = Math.round(axis.y1 * sy);
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps == 0) return;
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            int x = Math.round(x0 + (x1 - x0) * t), y = Math.round(y0 + (y1 - y0) * t);
            graphics.fill(x, y, x + 1, y + 1, axis.color);
        }
    }
}
