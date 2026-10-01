package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Fitted attachment models on the posed gun, every context. Slot frame = parent node (rail: node rotation, origin on
 * {@code start -> end} at {@code notch * pitch / length}) x slot {@code transform} x placement {@code transform}
 * (each MW {@code applyTransform}: {@code T S Ry Rx Rz}) x magnifier {@code folded} while down. Render thread.
 */
public final class MountRender {
    private static final Map<GemRenderGltfModel, Matrix4f[]> REST = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Vector3f> CENTRE = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Matrix4f[]> NO_LENS = new IdentityHashMap<>();
    private static final Matrix4f[] FRAME = new Matrix4f[Tree.MAX_DEPTH + 1];
    private static final Matrix4f DRAW = new Matrix4f();
    private static final Vector3f A = new Vector3f();
    private static final Vector3f B = new Vector3f();

    static {
        for (int i = 0; i < FRAME.length; i++) {
            FRAME[i] = new Matrix4f();
        }
    }

    private MountRender() {
    }

    /**
     * Aim points of the mounted sights, gun model space, in {@code Sights.list} order after the iron entry;
     * {@code frames}: mount frame (gun model space), {@code models}: null => not loaded.
     */
    public static final class Aims {
        public final Vector3f[] points = new Vector3f[16];
        public final boolean[] valid = new boolean[16];
        public final Matrix4f[] frames = new Matrix4f[16];
        /** Baked sight eye (exit pupil), in gun model space. */
        public final Matrix4f[] eyeFrames = new Matrix4f[16];
        public final boolean[] anchored = new boolean[16];
        public final GemRenderGltfModel[] models = new GemRenderGltfModel[16];
        public int count;

        {
            for (int i = 0; i < points.length; i++) {
                points[i] = new Vector3f();
                frames[i] = new Matrix4f();
                eyeFrames[i] = new Matrix4f();
            }
        }
    }

    /**
     * {@code gun}: posed gun palette ({@code table} its nodes). {@code pose}: gun model space -> {@code pass}; null =>
     * nothing drawn. {@code aims}: filled when non-null.
     */
    public static void draw(GunDef def, GunState s, NodeTable table, Matrix4f[] gun, @Nullable Matrix4f pose,
                            int light, int overlay, DirectPass pass, @Nullable Aims aims) {
        if (aims != null) {
            aims.count = 0;
        }
        if (s.attachments().isEmpty()) {
            return;
        }
        FRAME[0].identity();
        level(def, s, def.slots(), s.attachments(), table, gun, 0, pose, light, overlay, pass, aims, true, null);
    }

    /** Mounted models posed as drawn (rest, non-PiP lens zeroed); {@code frame}: model -> gun model space. */
    interface Visitor {
        void mount(GemRenderGltfModel model, Matrix4f[] rest, Matrix4fc frame);
    }

    /** Every loaded mounted model of {@code s} on the posed gun palette {@code gun}. */
    static void visit(GunDef def, GunState s, NodeTable table, Matrix4f[] gun, Visitor v) {
        if (s.attachments().isEmpty()) {
            return;
        }
        FRAME[0].identity();
        level(def, s, def.slots(), s.attachments(), table, gun, 0, null, 0, 0, DirectPass.HAND, null, true, v);
    }

    private static void level(GunDef def, GunState s, Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level,
                              NodeTable table, Matrix4f[] palette, int depth, @Nullable Matrix4f pose, int light,
                              int overlay,
                              DirectPass pass, @Nullable Aims aims, boolean top, @Nullable Visitor visit) {
        for (Slot slot : Slot.values()) {
            Mount m = level.get(slot);
            GunDef.SlotDef sd = defs.get(slot);
            if (m == null || sd == null || depth + 1 >= FRAME.length) {
                continue;
            }
            AttachmentDef a = m.def();
            GunDef.Placement pl = sd.placement().get(a.id());
            Matrix4f f = FRAME[depth + 1].set(FRAME[depth]);
            String node = pl != null && pl.node() != null ? pl.node() : sd.node();
            int n = node == null ? -1 : table.slotOfName(node);
            if (top && sd.rail() != null) {
                GunDef.Rail r = def.rails().get(sd.rail());
                palette[table.slotOfName(r.start())].getTranslation(A);
                palette[table.slotOfName(r.end())].getTranslation(B);
                A.lerp(B, Math.min(m.notch() * GunDef.Rail.PITCH_MM / r.length(), 1));
                if (n >= 0) {
                    f.mul(DRAW.set(palette[n]).setTranslation(A));
                } else {
                    f.translate(A);
                }
            } else if (n >= 0) {
                f.mul(palette[n]);
            }
            mw(f, sd.transform());
            if (pl != null) {
                mw(f, pl.transform());
            }
            if (def.anchors() != null && a.anchors() != null && a.anchors().has("mount_base")) {
                f.mul(a.anchors().require("mount_base").invertAffine());
            }
            if (a.magnifier() != null && !s.magnifier()) {
                mw(f, a.magnifier().folded());
            }
            GemRenderGltfModel model = a.display().model() == null ? null : GunModels.model(a.display().model());
            Matrix4f[] rest = model == null ? null : rest(model);
            if (model != null && visit != null) {
                visit.mount(model, drawn(model, rest, a.sight()), f);
            }
            if (model != null && pose != null) {
                DirectRenderer.submit(model, drawn(model, rest, a.sight()), null, DRAW.set(pose).mul(f), light,
                        overlay, 0xFFFFFFFF, pass, VariantUv.NONE, Paint.NONE, 0, rest);
                if (pass == DirectPass.HAND) {
                    NodePoints.capture(a.id().toString(), model.layout().nodeTable(), rest, DRAW);
                }
            }
            if (aims != null) {
                for (int channel = 0; channel < a.sightCount() && aims.count < aims.points.length; channel++) {
                    AttachmentDef.Sight mode = a.sight(channel);
                    int k = aims.count++;
                    aims.frames[k].set(f);
                    aims.models[k] = model;
                    boolean hinted = !a.alternateSights().isEmpty();
                    aims.anchored[k] = model != null && a.anchors() != null && (hinted || def.anchors() != null);
                    String aim = pl != null && pl.aimNode() != null && !hinted
                            ? pl.aimNode() : mode.aimNode();
                    int as = model == null || aim == null ? -1 : model.layout().nodeTable().slotOfName(aim);
                    aims.valid[k] = aims.anchored[k] || as >= 0
                            || model != null && (pl == null || pl.aimOffset() == null);
                    if (aims.anchored[k]) {
                        NodeTable at = model.layout().nodeTable();
                        aims.eyeFrames[k].set(f).mul(rest[at.slotOfName(hinted ? aim : "sight_eye")]);
                        DRAW.set(aims.eyeFrames[k]).getTranslation(aims.points[k]);
                    } else if (as >= 0) {
                        DRAW.set(f).mul(rest[as]).getTranslation(aims.points[k]);
                    } else if (aims.valid[k]) {
                        f.transformPosition(centre(model, rest), aims.points[k]);
                    }
                }
            }
            if (!m.children().isEmpty() && model != null) {
                level(def, s, a.slots(), m.children(), model.layout().nodeTable(), rest, depth + 1, pose, light,
                        overlay, pass, aims, false, visit);
            } else if (aims != null && !m.children().isEmpty()) {
                skip(a.slots(), m.children(), aims);
            }
        }
    }

    /** Rest-pose bounds centre, model space: sight without {@code aimNode} or placement {@code aimOffset}. */
    private static Vector3f centre(GemRenderGltfModel model, Matrix4f[] rest) {
        Vector3f c = CENTRE.get(model);
        if (c == null) {
            SkinnedBounds b = model.bounds();
            float[] box = new float[6];
            Vector3f lo = new Vector3f(Float.POSITIVE_INFINITY);
            Vector3f hi = new Vector3f(Float.NEGATIVE_INFINITY);
            Vector3f q = new Vector3f();
            for (int i = 0; i < b.size(); i++) {
                b.box(i, box);
                for (int k = 0; k < 8; k++) {
                    rest[b.slot(i)].transformPosition(box[(k & 1) != 0 ? 3 : 0], box[(k & 2) != 0 ? 4 : 1],
                            box[(k & 4) != 0 ? 5 : 2], q);
                    lo.min(q);
                    hi.max(q);
                }
            }
            c = lo.add(hi).mul(0.5F);
            CENTRE.put(model, c);
        }
        return c;
    }

    /** Non-PiP sight: lens mesh = reticle window ({@link Reticle}), never drawn (opaque glass). Else {@code rest}. */
    private static Matrix4f[] drawn(GemRenderGltfModel model, Matrix4f[] rest, @Nullable AttachmentDef.Sight sight) {
        if (sight == null || sight.lensNode() == null || ScopeMath.pip(sight)) {
            return rest;
        }
        Matrix4f[] r = NO_LENS.get(model);
        if (r == null) {
            r = rest.clone();
            int lens = model.layout().nodeTable().slotOfName(sight.lensNode());
            if (lens >= 0) {
                r[lens] = new Matrix4f().zero();
            }
            NO_LENS.put(model, r);
        }
        return r;
    }

    /** Bounded: a resource reload replaces every model. */
    static Matrix4f[] rest(GemRenderGltfModel model) {
        Matrix4f[] r = REST.get(model);
        if (r == null) {
            if (REST.size() > 256) {
                REST.clear();
                CENTRE.clear();
                NO_LENS.clear();
            }
            r = model.restPalette();
            REST.put(model, r);
        }
        return r;
    }

    /** Children of an unloaded model: their aim points stay invalid, the list keeps its order. */
    private static void skip(Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level, Aims aims) {
        for (Slot slot : Slot.values()) {
            Mount m = level.get(slot);
            if (m == null || !defs.containsKey(slot)) {
                continue;
            }
            for (int channel = 0; channel < m.def().sightCount() && aims.count < aims.points.length; channel++) {
                aims.models[aims.count] = null;
                aims.anchored[aims.count] = false;
                aims.valid[aims.count++] = false;
            }
            skip(m.def().slots(), m.children(), aims);
        }
    }

    /** MW {@code applyTransform}: {@code T S Ry Rx Rz}. */
    public static void mw(Matrix4f m, Transform t) {
        m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY(ViewmodelMath.rad(t.rotate().y()))
                .rotateX(ViewmodelMath.rad(t.rotate().x()))
                .rotateZ(ViewmodelMath.rad(t.rotate().z()));
    }
}
