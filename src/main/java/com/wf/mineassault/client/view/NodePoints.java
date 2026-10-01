package com.wf.mineassault.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.MineAssault;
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

    private static final List<Point> POINTS = new ArrayList<>();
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
        point("hip pivot", pivot, 0xFFFF50CB, true);
        point("butt", butt, 0xFFFFAA33, true);
    }

    static void capture(String prefix, NodeTable table, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!enabled() || pose.isEmpty()) {
            return;
        }
        projection(modelToPose);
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
        String header = pose + " | nodes " + visibleNodes + "/" + totalNodes + " visible";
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
}
