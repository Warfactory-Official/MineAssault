package com.wf.mineassault.anim.debug;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Where the held gun's nodes are on screen, for dragging them in the view. While the hold editor is open it records, from
 * the first-person draw, the window-pixel position of every semantic anchor and of the selected node, plus how far a
 * step along each of that node's parent-space axes moves it on screen (the 2x3 Jacobian a drag is turned back through).
 */
public final class HoldGizmo implements ViewObserver {
    public static final HoldGizmo INSTANCE = new HoldGizmo();
    /** Parent-space probe length (model units) the Jacobian is measured with. */
    public static final float PROBE = 0.05F;

    public record Marker(String node, String label, float x, float y) {
    }

    private final List<Marker> markers = new ArrayList<>();
    private final List<Marker> building = new ArrayList<>();
    private String wanted;
    private boolean active;
    /** Selected node's screen position and per-axis screen steps (px per {@link #PROBE}); null node = not captured yet. */
    private String capturedNode;
    private final float[] origin = new float[2];
    private final float[][] axes = new float[3][2];
    private final Matrix4f base = new Matrix4f();
    private final Vector4f clip = new Vector4f();

    private HoldGizmo() {
    }

    public static void enable(boolean on) {
        if (on == INSTANCE.active) {
            return;
        }
        INSTANCE.active = on;
        INSTANCE.capturedNode = null;
        INSTANCE.markers.clear();
        if (on) {
            ViewObservers.register(INSTANCE);
        } else {
            ViewObservers.unregister(INSTANCE);
        }
    }

    public static void select(String node) {
        INSTANCE.wanted = node;
        INSTANCE.capturedNode = null;
    }

    public List<Marker> markers() {
        return markers;
    }

    /** Screen position of the selected node as last drawn, or null before the first frame after a selection change. */
    public float[] origin(String node) {
        return node != null && node.equals(capturedNode) ? origin : null;
    }

    /** Parent-space translation (model units) that moves the selected node by {@code (dx, dy)} px; null if unknown. */
    public float[] solve(String node, float dx, float dy, int onlyAxis) {
        if (node == null || !node.equals(capturedNode)) {
            return null;
        }
        float[] out = new float[3];
        if (onlyAxis >= 0) {
            float jx = axes[onlyAxis][0], jy = axes[onlyAxis][1];
            float n = jx * jx + jy * jy;
            if (n < 1e-4F) {
                return null;
            }
            out[onlyAxis] = (jx * dx + jy * dy) / n * PROBE;
            return out;
        }
        // min-norm solution of J t = d over the three axes: t = Jt (J Jt + eps I)^-1 d
        float a = 0, b = 0, c = 0;
        for (int k = 0; k < 3; k++) {
            a += axes[k][0] * axes[k][0];
            b += axes[k][0] * axes[k][1];
            c += axes[k][1] * axes[k][1];
        }
        float eps = 1e-3F * (a + c) + 1e-6F;
        a += eps;
        c += eps;
        float det = a * c - b * b;
        if (det < 1e-9F) {
            return null;
        }
        float ux = (c * dx - b * dy) / det, uy = (-b * dx + a * dy) / det;
        for (int k = 0; k < 3; k++) {
            out[k] = (axes[k][0] * ux + axes[k][1] * uy) * PROBE;
        }
        return out;
    }

    @Override
    public void frameBegin() {
        building.clear();
    }

    @Override
    public void nodes(String prefix, NodeTable table, SemanticRig rig, Matrix4f[] palette, Matrix4fc modelToPose) {
        if (!active || !"gun".equals(prefix)) {
            return;
        }
        base.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(modelToPose);
        Vector3f p = new Vector3f();
        rig.roles().forEach((role, node) -> {
            int slot = node.nodeSlot();
            if (slot < 0 || slot >= palette.length || !MARKED.contains(role)) {
                return;
            }
            float[] s = screen(palette[slot].getTranslation(p));
            if (s != null) {
                building.add(new Marker(node.gltfNodeName(), role.key(), s[0], s[1]));
            }
        });
        markers.clear();
        markers.addAll(building);
        int slot = wanted == null ? -1 : table.slotOfName(wanted);
        if (slot < 0 || slot >= palette.length) {
            capturedNode = null;
            return;
        }
        Vector3f o = palette[slot].getTranslation(new Vector3f());
        float[] so = screen(o);
        if (so == null) {
            capturedNode = null;
            return;
        }
        int parent = table.parentSlots()[slot];
        Matrix4f pm = parent >= 0 && parent < palette.length ? palette[parent] : new Matrix4f();
        Vector3f dir = new Vector3f();
        for (int k = 0; k < 3; k++) {
            dir.set(k == 0 ? PROBE : 0, k == 1 ? PROBE : 0, k == 2 ? PROBE : 0);
            pm.transformDirection(dir);
            float[] sk = screen(new Vector3f(o).add(dir));
            if (sk == null) {
                capturedNode = null;
                return;
            }
            axes[k][0] = sk[0] - so[0];
            axes[k][1] = sk[1] - so[1];
        }
        origin[0] = so[0];
        origin[1] = so[1];
        capturedNode = wanted;
    }

    private static final java.util.Set<RigRole> MARKED = java.util.EnumSet.of(RigRole.GRIP_RIGHT, RigRole.GRIP_LEFT,
            RigRole.TRIGGER, RigRole.MAG_SOCKET, RigRole.MAG_DROP, RigRole.SLIDE, RigRole.MUZZLE, RigRole.BREECH);

    /** Model-space point to window pixels through the hand projection; null when behind the camera. */
    private float[] screen(Vector3f model) {
        clip.set(model, 1);
        base.transform(clip);
        if (!(clip.w > 1e-5F)) {
            return null;
        }
        var win = Minecraft.getInstance().getWindow();
        return new float[]{(clip.x / clip.w + 1) * win.getWidth() / 2F, (1 - clip.y / clip.w) * win.getHeight() / 2F};
    }
}
