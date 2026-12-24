package com.wf.mineassault.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.attach.Bipods;
import com.wf.mineassault.attach.Muzzles;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.*;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.mineassault.view.debug.ViewObserver;
import com.wf.mineassault.view.debug.ViewObservers;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fitted attachment models on the posed gun, every context. Frame = parent {@code mount_socket} (rail: rail frame at
 * {@code notch * pitch}) x S(child / parent metres per unit) x inverse(MOUNT) x magnifier {@code folded} by
 * {@code 1 - flip}; integrated magnifier subtree x {@link Hinge#partial}(up, flip). {@code flip}: magnifier raised
 * [0, 1], default from the state. Render thread.
 */
public final class MountRender {
    private static final Map<GemRenderGltfModel, Matrix4f[]> REST = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Posed> NO_LENS = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Posed> UP = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, Posed> MID = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, int[]> MOVING = new IdentityHashMap<>();
    private static final Matrix4f HINGE = new Matrix4f();
    private static final Matrix4f UP_DELTA = new Matrix4f();
    private static final Matrix4f[] FRAME = new Matrix4f[Tree.MAX_DEPTH + 1];
    private static final Matrix4f DRAW = new Matrix4f();
    private static final Matrix4f SEAT = new Matrix4f();
    private static final Matrix4f MOUNT_INVERSE = new Matrix4f();
    private static final Matrix4f MOUNT_FRAME = new Matrix4f();
    /** {@link #animate}: mount drawn with {@link #animPalette}; null => rest. */
    @Nullable
    private static List<Slot> animPath;
    @Nullable
    private static Matrix4f[] animPalette;
    private static boolean found;
    /** {@link #deploy}: bipod attachments drawn at this progress [0, 1]. */
    private static float deployed;
    private static final Map<GemRenderGltfModel, Posed> BIPOD = new IdentityHashMap<>();
    private static final Map<GemRenderGltfModel, int[][]> LEGS = new IdentityHashMap<>();
    private static final Matrix4f SWING = new Matrix4f();
    private static final Matrix4f FRAME_H = new Matrix4f();
    private static final Vector3f PIVOT = new Vector3f();
    /** {@link #deploy}: rest surface plane, draw-pose space, + above; {@code hasGround} false => legs at full swing. */
    private static final Vector4f GROUND = new Vector4f();
    private static boolean hasGround;
    private static final Vector4f PLANE = new Vector4f();
    private static final Matrix4f PLANE_FRAME = new Matrix4f();
    private static final Vector3f FOOT = new Vector3f(), LEG = new Vector3f(), REACH = new Vector3f();

    static {
        for (int i = 0; i < FRAME.length; i++) {
            FRAME[i] = new Matrix4f();
        }
    }

    private MountRender() {
    }

    /**
     * Mounted sight channels, gun model space, in {@code Sights.list} order after the iron entry: {@code points} eye,
     * {@code eyeFrames} SIGHT_EYE, {@code frames} mount frame; {@code models} / {@code valid}: null / false => not loaded.
     */
    public static final class Aims {
        public final Vector3f[] points = new Vector3f[16];
        public final boolean[] valid = new boolean[16];
        public final Matrix4f[] frames = new Matrix4f[16];
        public final Matrix4f[] eyeFrames = new Matrix4f[16];
        public final GemRenderGltfModel[] models = new GemRenderGltfModel[16];
        public int count;
        /** Magnifier hand contact, gun model space (slot: mount; integrated: magnifier lens), posed; valid => set. */
        public final Vector3f grab = new Vector3f();
        public boolean grabValid;

        {
            for (int i = 0; i < points.length; i++) {
                points[i] = new Vector3f();
                frames[i] = new Matrix4f();
                eyeFrames[i] = new Matrix4f();
            }
        }
    }

    /**
     * {@code gun}: posed gun palette. {@code pose}: gun model space -> {@code pass}; null =>
     * nothing drawn. {@code aims}: filled when non-null.
     */
    public static void draw(GunDef def, GunState s, Matrix4f[] gun, @Nullable Matrix4f pose,
                            int light, int overlay, DirectPass pass, @Nullable Aims aims) {
        draw(def, s, s.magnifier() ? 1 : 0, gun, pose, light, overlay, pass, aims);
    }

    public static void draw(GunDef def, GunState s, float flip, Matrix4f[] gun, @Nullable Matrix4f pose,
                            int light, int overlay, DirectPass pass, @Nullable Aims aims) {
        if (aims != null) {
            aims.count = 0;
            aims.grabValid = false;
        }
        if (s.attachments().isEmpty()) {
            return;
        }
        FRAME[0].identity();
        level(def, def.semanticRig(), def.metresPerUnit(), s, flip, def.slots(), s.attachments(), gun, 0, pose,
                light, overlay, pass, aims, null, new ArrayList<>());
    }

    /** Mounted models posed as drawn (rest, non-PiP lens zeroed); {@code frame}: model -> gun model space. */
    public interface Visitor {
        void mount(AttachmentDef attachment, List<Slot> path, GemRenderGltfModel model, Matrix4f[] rest,
                   Matrix4fc frame);
    }

    /** Every loaded mounted model of {@code s} on the posed gun palette {@code gun}. */
    public static void visit(GunDef def, GunState s, Matrix4f[] gun, Visitor v) {
        visit(def, s, s.magnifier() ? 1 : 0, gun, v);
    }

    public static void visit(GunDef def, GunState s, float flip, Matrix4f[] gun, Visitor v) {
        if (s.attachments().isEmpty()) {
            return;
        }
        FRAME[0].identity();
        level(def, def.semanticRig(), def.metresPerUnit(), s, flip, def.slots(), s.attachments(), gun, 0, null,
                0, 0, DirectPass.HAND, null, v, new ArrayList<>());
    }

    /** Bipod attachments drawn at {@code progress} (deploy, eased) until the next call; 0 => stowed. */
    public static void deploy(float progress) {
        deploy(progress, null);
    }

    /** {@code ground}: rest surface (draw-pose space, + above) the feet reach on drawn passes; null => full swing. */
    public static void deploy(float progress, @Nullable Vector4fc ground) {
        deployed = progress;
        hasGround = ground != null;
        if (ground != null) {
            GROUND.set(ground);
        }
    }

    /** Mount {@code path} drawn with {@code palette} (its model's nodes) until the next call; null => rest. */
    public static void animate(@Nullable List<Slot> path, @Nullable Matrix4f[] palette) {
        animPath = path;
        animPalette = palette;
    }

    /**
     * Selected {@link Underbarrel}'s node of the first of {@code roles} it has (none => its MOUNT), gun model space, as
     * drawn; false => none selected or its model not loaded.
     */
    public static boolean under(GunDef def, GunState state, Matrix4f[] palette, Matrix4f out, RigRole... roles) {
        List<Slot> under = Underbarrel.selected(state);
        if (under == null) {
            return false;
        }
        found = false;
        visit(def, state, palette, (attachment, path, model, rest, frame) -> {
            if (path.equals(under)) {
                SemanticRig r = attachment.semanticRig();
                RigRole at = RigRole.MOUNT;
                for (int i = roles.length - 1; i >= 0; i--) {
                    if (r.has(roles[i])) {
                        at = roles[i];
                    }
                }
                out.set(frame).mul(rest[r.require(at).nodeSlot()]);
                found = true;
            }
        });
        return found;
    }

    /** Host magazine hold (left hand, armed launcher) below MAG_SOCKET, gun model metres (+Y up, +Z back). */
    private static final Vector3fc MAG_HOLD = new Vector3f(0, -0.055F, 0.015F);

    /** Armed underbarrel without {@code grip_left} (launcher: left hand holds the host's magazine). */
    public static boolean launcherHold(GunState state) {
        List<Slot> under = Underbarrel.selected(state);
        return under != null && !Tree.mount(state.attachments(), under).def().semanticRig().has(RigRole.GRIP_LEFT);
    }

    /** {@code socket} (posed MAG_SOCKET, model units) -> its magazine hold point. */
    public static Vector3f magHold(Matrix4fc socket, float metresPerUnit, Vector3f out) {
        return socket.getTranslation(out).fma(1 / metresPerUnit, MAG_HOLD);
    }

    /** Selected {@link Underbarrel}'s model, {@code out} = its frame (model -> gun model space); null => none / unloaded. */
    @Nullable
    public static GemRenderGltfModel underFrame(GunDef def, GunState state, Matrix4f[] palette, Matrix4f out) {
        List<Slot> under = Underbarrel.selected(state);
        if (under == null) {
            return null;
        }
        underModel = null;
        visit(def, state, palette, (attachment, path, model, rest, frame) -> {
            if (path.equals(under)) {
                out.set(frame);
                underModel = model;
            }
        });
        return underModel;
    }

    @Nullable
    private static GemRenderGltfModel underModel;

    /**
     * Shot exit in gun model space, posed: selected {@link Underbarrel}'s MUZZLE, else {@link SemanticMount#muzzlePath}
     * exit, else the gun's own.
     */
    public static Matrix4f muzzle(GunDef def, GunState state, Matrix4f[] palette, Matrix4f out) {
        if (under(def, state, palette, out, RigRole.MUZZLE)) {
            return out;
        }
        out.set(palette[def.semanticRig().require(RigRole.MUZZLE).nodeSlot()]);
        List<Slot> exit = Muzzles.muzzlePath(def, state.attachments());
        if (exit != null) {
            visit(def, state, palette, (attachment, path, model, rest, frame) -> {
                if (path.equals(exit)) {
                    out.set(frame).mul(rest[attachment.semanticRig().require(RigRole.MUZZLE).nodeSlot()]);
                }
            });
        }
        return out;
    }

    private static void level(GunDef def, SemanticRig parentSemantic, float parentMetresPerUnit,
                              GunState s, float flip, Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level,
                              Matrix4f[] palette, int depth, @Nullable Matrix4f pose, int light, int overlay,
                              DirectPass pass, @Nullable Aims aims, @Nullable Visitor visit,
                              List<Slot> path) {
        for (Map.Entry<Slot, Mount> entry : level.entrySet()) {
            Slot slot = entry.getKey();
            Mount m = entry.getValue();
            GunDef.SlotDef sd = defs.get(slot);
            if (m == null || sd == null || depth + 1 >= FRAME.length) {
                continue;
            }
            path.add(slot);
            AttachmentDef a = m.def();
            Matrix4f f = FRAME[depth + 1].set(FRAME[depth]);
            Matrix4f socket;
            if (sd.rail() != null) {
                SemanticInterface rail = parentSemantic.interfaceById(sd.rail());
                socket = SemanticMount.railFrame(palette[rail.require(RigRole.RAIL_START).nodeSlot()],
                        palette[rail.require(RigRole.RAIL_END).nodeSlot()], m.notch() * GunDef.Rail.PITCH_MM,
                        parentMetresPerUnit, DRAW);
            } else {
                socket = SemanticMount.socket(parentSemantic, slot.key(), palette, DRAW);
            }
            f.mul(SemanticMount.attach(socket, a.semanticRig().require(RigRole.MOUNT).referenceTransform(MOUNT_FRAME),
                    parentMetresPerUnit, a.metresPerUnit(parentMetresPerUnit), SEAT, MOUNT_INVERSE));
            boolean integrated = a.magnifier() != null && a.magnifier().channel() != null;
            boolean hinged = a.magnifier() != null && a.magnifierHinged();
            if (a.magnifier() != null && !integrated && !hinged && flip < 1) {
                f.mul(Hinge.partial(mw(HINGE.identity(), a.magnifier().folded()), 1 - flip, HINGE));
            }
            GemRenderGltfModel model = GunModels.model(a.display().model());
            Matrix4f[] rest = model == null ? null : rest(model);
            Posed posed = model == null ? null : a.slot().equals(Slot.BIPOD) && deployed > 0
                    ? bipodPosed(model, rest, a, deployed, pose != null && hasGround
                    ? PLANE_FRAME.set(pose).mul(f).transformTranspose(PLANE.set(GROUND)) : null)
                    : posed(model, rest, a, integrated ? flip : hinged ? 1 - flip : 0);
            Matrix4f[] drawn = posed == null ? null : animPalette != null && path.equals(animPath) ? animPalette
                    : posed.drawn;
            if (model != null && visit != null) {
                visit.mount(a, path, model, drawn, f);
            }
            if (model != null && pose != null) {
                DirectRenderer.submitPalette(model, drawn, null,
                        DRAW.set(pose).mul(f), light,
                        overlay, ViewObservers.get().tint(ViewObserver.Part.GUN), pass, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, rest);
                if (pass == DirectPass.HAND) {
                    Matrix4f[] at = drawn == posed.drawn ? posed.posed : drawn;
                    ViewObservers.get().nodes(a.id().toString(), model.layout().nodeTable(), a.semanticRig(), at, DRAW);
                }
            }
            if (aims != null && a.magnifier() != null) {
                aims.grabValid = model != null;
                f.getTranslation(aims.grab);
            }
            if (aims != null) {
                for (int channel = 0; channel < a.sightCount() && aims.count < aims.points.length; channel++) {
                    AttachmentDef.Sight mode = a.sight(channel);
                    if (integrated && model != null && a.magnified(mode)) {
                        DRAW.set(f).mul(posed.posed[model.layout().nodeTable().slotOfName(a.lensNode(mode))])
                                .getTranslation(aims.grab);
                    }
                    if (!a.listed(mode, s.magnifier())) {
                        continue;
                    }
                    int k = aims.count++;
                    aims.frames[k].set(f);
                    if (a.magnified(mode)) {
                        aims.frames[k].mul(a.magnifierUp(UP_DELTA));
                    }
                    aims.models[k] = model;
                    aims.valid[k] = model != null;
                    if (model != null) {
                        aims.eyeFrames[k].set(aims.frames[k])
                                .mul(rest[model.layout().nodeTable().slotOfName(a.eyeNode(mode))]);
                        aims.eyeFrames[k].getTranslation(aims.points[k]);
                    }
                }
            }
            if (!m.children().isEmpty() && model != null) {
                level(def, a.semanticRig(), a.metresPerUnit(parentMetresPerUnit), s, flip, a.slots(), m.children(),
                        rest, depth + 1, pose, light, overlay, pass, aims, visit,
                        path);
            } else if (aims != null && !m.children().isEmpty()) {
                skip(a.slots(), m.children(), aims, s.magnifier());
            }
            path.removeLast();
        }
    }

    /** {@code posed}: rest, integrated magnifier subtree hinged; {@code drawn}: + non-PiP lenses zeroed. */
    private record Posed(Matrix4f[] posed, Matrix4f[] drawn) {
    }

    /** {@code flip} 0 => rest (cached), 1 => cached moved pose (raised; hinged add-on: folded), between => per-model scratch recomputed. */
    private static Posed posed(GemRenderGltfModel model, Matrix4f[] rest, AttachmentDef a, float flip) {
        if (flip <= 0) {
            return NO_LENS.computeIfAbsent(model, m -> new Posed(rest, drawn(m, rest, a)));
        }
        Posed p = (flip >= 1 ? UP : MID).get(model);
        if (p != null && flip >= 1) {
            return p;
        }
        if (p == null) {
            p = new Posed(fresh(rest.length), fresh(rest.length));
            (flip >= 1 ? UP : MID).put(model, p);
        }
        Hinge.partial(a.magnifierHinged() ? mw(UP_DELTA.identity(), a.magnifier().folded())
                : a.magnifierUp(UP_DELTA), flip, HINGE);
        for (int i = 0; i < rest.length; i++) {
            p.posed[i].set(rest[i]);
        }
        for (int i : moving(model, a)) {
            p.posed[i].set(HINGE).mul(rest[i]);
        }
        Matrix4f[] lensless = posed(model, rest, a, 0).drawn;
        for (int i = 0; i < rest.length; i++) {
            p.drawn[i].set(p.posed[i]);
            if (lensless[i] != rest[i]) {
                p.drawn[i].zero();
            }
        }
        return p;
    }

    /**
     * Legs swung about the {@code bipod} frame's X axis through its origin, splayed about its Z axis (left -, right +).
     * {@code ground} (model space, + above): each leg stretched along itself in [{@link Bipods#LEG_MIN},
     * {@link Bipods#LEG_MAX}] so its contact lands on it, swung short of {@link Bipods#DEPLOY_DEG} when nearer.
     * Swing, splay, stretch x smoothstep({@code progress}); per-model scratch.
     */
    private static Posed bipodPosed(GemRenderGltfModel model, Matrix4f[] rest, AttachmentDef a, float progress,
                                    @Nullable Vector4fc ground) {
        Posed p = BIPOD.get(model);
        if (p == null) {
            p = new Posed(fresh(rest.length), fresh(rest.length));
            BIPOD.put(model, p);
        }
        for (int i = 0; i < rest.length; i++) {
            p.posed[i].set(rest[i]);
        }
        SemanticRig rig = a.semanticRig();
        rig.require(RigRole.BIPOD).referenceTransform(FRAME_H);
        FRAME_H.getTranslation(PIVOT);
        float e = progress * progress * (3 - 2 * Math.min(progress, 1));
        int[][] legs = LEGS.computeIfAbsent(model, m -> new int[][]{
                subtree(m, rig.require(RigRole.BIPOD_LEG_LEFT).gltfNodeName()),
                subtree(m, rig.require(RigRole.BIPOD_LEG_RIGHT).gltfNodeName())});
        float deploy = (float) Math.toRadians(Bipods.DEPLOY_DEG);
        for (int side = 0; side < 2; side++) {
            float splay = (side == 0 ? -1 : 1) * (float) Math.toRadians(Bipods.SPLAY_DEG);
            float swing = deploy, stretch = 1;
            if (ground != null) {
                rest[rig.require(side == 0 ? RigRole.BIPOD_LEFT_CONTACT : RigRole.BIPOD_RIGHT_CONTACT).nodeSlot()]
                        .getTranslation(FOOT).sub(PIVOT, LEG);
                float hinge = ground.x() * PIVOT.x + ground.y() * PIVOT.y + ground.z() * PIVOT.z + ground.w();
                float down = reach(ground, splay, deploy), need = down < 0 ? -hinge / down : Float.NaN;
                if (need >= Bipods.LEG_MIN) {
                    stretch = Math.min(need, Bipods.LEG_MAX);
                } else if (need < Bipods.LEG_MIN) {
                    stretch = Bipods.LEG_MIN;
                    float lo = 0, hi = deploy;
                    for (int i = 0; i < 16; i++) {
                        float mid = (lo + hi) / 2;
                        if (hinge + stretch * reach(ground, splay, mid) > 0) {
                            lo = mid;
                        } else {
                            hi = mid;
                        }
                    }
                    swing = lo;
                }
            }
            legSwing(splay * e, swing * e, 1 + (stretch - 1) * e);
            for (int i : legs[side]) {
                p.posed[i].set(SWING).mul(rest[i]);
            }
        }
        for (int i = 0; i < rest.length; i++) {
            p.drawn[i].set(p.posed[i]);
        }
        return p;
    }

    /** {@code ground} normal . (leg {@link #LEG} swung by {@code splay}, {@code swing}): < 0 => reaches down. */
    private static float reach(Vector4fc ground, float splay, float swing) {
        basisInverse(FRAME_H).transformDirection(LEG, REACH);
        REACH.rotateX(swing).rotateZ(splay);
        basis(FRAME_H).transformDirection(REACH);
        return ground.x() * REACH.x + ground.y() * REACH.y + ground.z() * REACH.z;
    }

    /** {@link #SWING} = T(pivot) B Rz(splay) Rx(swing) B^-1 S(leg {@link #LEG}, stretch) T(-pivot). */
    private static void legSwing(float splay, float swing, float stretch) {
        STRETCH.identity();
        if (stretch != 1) {
            float k = (stretch - 1) / LEG.lengthSquared();
            STRETCH.m00(1 + k * LEG.x * LEG.x).m01(k * LEG.x * LEG.y).m02(k * LEG.x * LEG.z)
                    .m10(k * LEG.y * LEG.x).m11(1 + k * LEG.y * LEG.y).m12(k * LEG.y * LEG.z)
                    .m20(k * LEG.z * LEG.x).m21(k * LEG.z * LEG.y).m22(1 + k * LEG.z * LEG.z);
        }
        SWING.translation(PIVOT).mul(basis(FRAME_H)).rotateZ(splay).rotateX(swing).mul(basisInverse(FRAME_H))
                .mul(STRETCH).translate(-PIVOT.x, -PIVOT.y, -PIVOT.z);
    }

    private static final Matrix4f STRETCH = new Matrix4f();

    private static final Matrix4f BASIS = new Matrix4f();

    /** Rotation part of {@code frame}, normalised. */
    private static Matrix4f basis(Matrix4f frame) {
        return BASIS.identity().set3x3(frame).normalize3x3();
    }

    private static final Matrix4f BASIS_INV = new Matrix4f();

    private static Matrix4f basisInverse(Matrix4f frame) {
        return BASIS_INV.set(basis(frame)).transpose();
    }

    private static Matrix4f[] fresh(int n) {
        Matrix4f[] r = new Matrix4f[n];
        for (int i = 0; i < n; i++) {
            r[i] = new Matrix4f();
        }
        return r;
    }

    /** Palette slots under the {@code magnifier} role node, itself included. */
    private static int[] moving(GemRenderGltfModel model, AttachmentDef a) {
        return MOVING.computeIfAbsent(model,
                m -> subtree(m, a.semanticRig().require(RigRole.MAGNIFIER).gltfNodeName()));
    }

    /** Palette slots under node {@code name}, itself included. */
    private static int[] subtree(GemRenderGltfModel m, String name) {
        var table = m.layout().nodeTable();
        int hinge = table.slotOfName(name);
        int[] parents = table.parentSlots();
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < table.nodeCount(); i++) {
            for (int j = i; j >= 0; j = parents[j]) {
                if (j == hinge) {
                    out.add(i);
                    break;
                }
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Non-PiP channels: lens mesh = reticle window ({@link Reticle}), never drawn (opaque glass). Else {@code rest}. */
    private static Matrix4f[] drawn(GemRenderGltfModel model, Matrix4f[] rest, AttachmentDef a) {
        Matrix4f[] r = rest;
        for (int channel = 0; channel < a.sightCount(); channel++) {
            AttachmentDef.Sight sight = a.sight(channel);
            if (!sight.pip()) {
                r = withoutLens(r, model.layout().nodeTable().slotOfName(a.lensNode(sight)));
            }
        }
        return r;
    }

    /** Return a render palette with only the selected lens surface removed; the cached rest palette stays untouched. */
    static Matrix4f[] withoutLens(Matrix4f[] rest, int lensSlot) {
        Matrix4f[] result = rest.clone();
        if (lensSlot >= 0 && lensSlot < result.length) {
            result[lensSlot] = new Matrix4f().zero();
        }
        return result;
    }

    /** Bounded: a resource reload replaces every model. */
    static Matrix4f[] rest(GemRenderGltfModel model) {
        Matrix4f[] r = REST.get(model);
        if (r == null) {
            if (REST.size() > 256) {
                REST.clear();
                NO_LENS.clear();
                UP.clear();
                MID.clear();
                MOVING.clear();
                BIPOD.clear();
                LEGS.clear();
            }
            r = model.restPalette();
            REST.put(model, r);
        }
        return r;
    }

    /** Children of an unloaded model: their aim points stay invalid, the list keeps its order. */
    private static void skip(Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level, Aims aims, boolean up) {
        for (Map.Entry<Slot, Mount> entry : level.entrySet()) {
            Slot slot = entry.getKey();
            Mount m = entry.getValue();
            if (m == null || !defs.containsKey(slot)) {
                continue;
            }
            for (int channel = 0; channel < m.def().sightCount() && aims.count < aims.points.length; channel++) {
                if (m.def().listed(m.def().sight(channel), up)) {
                    aims.models[aims.count] = null;
                    aims.valid[aims.count++] = false;
                }
            }
            skip(m.def().slots(), m.children(), aims, up);
        }
    }

    /** MW {@code applyTransform}: {@code T S Ry Rx Rz}. */
    public static Matrix4f mw(Matrix4f m, Transform t) {
        return m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY(ViewmodelMath.rad(t.rotate().y()))
                .rotateX(ViewmodelMath.rad(t.rotate().x()))
                .rotateZ(ViewmodelMath.rad(t.rotate().z()));
    }
}
