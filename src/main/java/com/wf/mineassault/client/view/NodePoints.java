package com.wf.mineassault.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.anim.RigNode;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticRig;
import com.wf.mineassault.client.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** First-person node origin overlay, projected through the same hand matrix used to draw each model. */
public final class NodePoints {
    private record Point(float x, float y, String name, int color, boolean label) {
    }
    private record Axis(float x0, float y0, float x1, float y1, String name, int color) {
    }

    private static final List<Point> POINTS = new ArrayList<>();
    private static final List<Axis> AXES = new ArrayList<>();
    private static final Matrix4f BASE = new Matrix4f();
    private static final Vector4f CLIP = new Vector4f();
    private static final Vector3f POSITION = new Vector3f();
    private static final Vector3f PIXEL = new Vector3f();
    private static String pose = "";
    private static String pocketLine = "", pivotLine = "";
    private static int totalNodes;
    private static int visibleNodes;
    private static Boolean override;

    private NodePoints() {
    }

    public static void register(RegisterGuiLayersEvent e) {
        e.registerAbove(VanillaGuiLayers.HOTBAR, MineAssault.id("node_points"), NodePoints::render);
    }

    public static boolean enabled() {
        return override != null ? override : ClientConfig.DEBUG_NODES.get();
    }

    public static boolean set(boolean value) {
        override = value;
        return value;
    }

    static void begin() {
        POINTS.clear();
        AXES.clear();
        pose = "";
        pocketLine = pivotLine = "";
        totalNodes = 0;
        visibleNodes = 0;
    }

    static void pose(boolean pistol, String contact, Vector3fc pocket, Vector3fc pivot, Vector3fc butt,
                     Matrix4fc viewToPose) {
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
        point("hip pivot", pivot, 0xFFFF50CB, true);
        point("butt", butt, 0xFFFFAA33, true);
    }

    static void capture(String prefix, NodeTable table, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!enabled() || pose.isEmpty()) {
            return;
        }
        projection(modelToPose);
        point(prefix + ":model_origin", new Vector3f(), 0xFFFFFFFF, true);
        totalNodes += table.nodeCount();
        for (int i = 0; i < table.nodeCount(); i++) {
            String name = table.nodeName(i);
            int color = color(name);
            boolean label = color != 0xFF80A8FF;
            palette[i].getTranslation(POSITION);
            int before = POINTS.size();
            point(prefix + ":" + name, POSITION, color, label);
            if (POINTS.size() != before) {
                visibleNodes++;
            }
        }
    }

    static void captureSemantic(String prefix, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!enabled() || pose.isEmpty()) return;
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

    static void captureHandTargets(NodeTable table, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!enabled() || pose.isEmpty()) return;
        projection(modelToPose);
        for (String name : new String[]{"Arm:Right:Hand", "Arm:Left:Hand"}) {
            int slot = table.slotOfName(name);
            if (slot >= 0) {
                palette[slot].getTranslation(POSITION);
                point(name.equals("Arm:Right:Hand") ? "hand_target:right" : "hand_target:left",
                        POSITION, 0xFFFF50CB, true);
            }
        }
    }

    /** Debug arm skeleton over the rendered meshes: body/shoulder -> elbow -> gun or motion palm. */
    static void captureArmBones(Matrix4fc modelToPose, Vector3fc rightShoulder, Vector3fc rightElbow,
                                Vector3fc rightPalm, Vector3fc leftShoulder, Vector3fc leftElbow,
                                Vector3fc leftPalm) {
        if (!enabled() || pose.isEmpty()) return;
        projection(modelToPose);
        armBone("right", rightShoulder, rightElbow, rightPalm, 0xFFFFB72B);
        armBone("left", leftShoulder, leftElbow, leftPalm, 0xFF52E8FF);
    }

    private static void armBone(String side, Vector3fc shoulder, Vector3fc elbow, Vector3fc palm, int color) {
        point("arm:" + side + ":shoulder", shoulder, color, true);
        point("arm:" + side + ":elbow", elbow, color, true);
        point("arm:" + side + ":palm", palm, color, true);
        addLine("arm:" + side + ":upper", shoulder, elbow, color);
        addLine("arm:" + side + ":lower", elbow, palm, color);
    }

    private static void addLine(String name, Vector3fc start, Vector3fc end, int color) {
        var window = Minecraft.getInstance().getWindow();
        Vector3f screenStart = new Vector3f(), screenEnd = new Vector3f();
        if (project(BASE, start, window.getWidth(), window.getHeight(), screenStart)
                && project(BASE, end, window.getWidth(), window.getHeight(), screenEnd)) {
            AXES.add(new Axis(screenStart.x, screenStart.y, screenEnd.x, screenEnd.y, name, color));
        }
    }

    private static void semanticPoint(String prefix, String label, RigNode node, Matrix4f[] palette) {
        int slot = node.nodeSlot();
        if (slot < 0 || slot >= palette.length) return;
        palette[slot].getTranslation(POSITION);
        point(prefix + ":" + label, POSITION, roleColor(node.role()), true);
    }

    private static int roleColor(RigRole role) {
        return switch (role) {
            case SIGHT_REAR, SIGHT_FRONT, SIGHT_EYE, SIGHT_LENS -> 0xFF4AFFFF;
            case GRIP_RIGHT, GRIP_LEFT, GRAB, PUMP_GRAB, CHARGING_GRAB, BOLT_GRAB, BUTT, CHEEK -> 0xFFFF50CB;
            case MUZZLE, BREECH, EJECT -> 0xFFFF8033;
            default -> 0xFFFFD44A;
        };
    }

    private static void addAxis(String name, RigNode from, RigNode to, Matrix4f[] palette, int color) {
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

    private static int color(String name) {
        if (name.startsWith("sight_") || name.contains("scope_view")) return 0xFF4AFFFF;
        if (name.startsWith("grip_") || name.contains("righthand_pos")) return 0xFFFF50CB;
        if (name.startsWith("socket_") || name.equals("mount_base")) return 0xFFFFD44A;
        return 0xFF80A8FF;
    }

    private static void projection(Matrix4fc modelToPose) {
        BASE.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(modelToPose);
    }

    private static void point(String name, Vector3fc position, int color, boolean label) {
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

    private static void render(GuiGraphics g, net.minecraft.client.DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (!enabled() || mc.options.hideGui || pose.isEmpty()) {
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
        g.drawString(mc.font, header, 4, 4, 0xFFFFFFFF);
        g.drawString(mc.font, pocketLine, 4, 14, 0xFFFFFFFF);
        g.drawString(mc.font, pivotLine, 4, 24, 0xFFFFFFFF);
        g.drawString(mc.font, nearestLine, 4, 34, 0xFF80A8FF);
        for (Point p : POINTS) {
            int x = Math.round(p.x * sx), y = Math.round(p.y * sy);
            g.fill(x - 2, y, x + 3, y + 1, p.color);
            g.fill(x, y - 2, x + 1, y + 3, p.color);
            if (p.label) {
                g.drawString(mc.font, p.name, x + 4, y - 4, p.color);
            }
        }
    }

    private static void drawLine(GuiGraphics graphics, Axis axis, float sx, float sy) {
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
