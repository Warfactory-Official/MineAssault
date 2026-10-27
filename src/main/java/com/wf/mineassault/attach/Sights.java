package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.ModelFrames;
import com.wf.mineassault.anim.RigRole;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticRig;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sights the mounted tree offers, both sides: iron (no top-level sight-kind mount, or no mounted sight at all) first,
 * then every mounted sight depth first, slots in {@link Slot} order. Never empty.
 */
public final class Sights {
    /**
     * Canted point aim, always offered when no listed sight is canted (laser / point shooting, no sight needed): virtual
     * sight line {@link #CANT_DEG} clockwise from behind about the bore, {@link #CANT_LIFT_MM} beyond the iron line's
     * height => gun rolled and low under the line of sight. Channel {@code CANTED}, path null, zoom 1.
     */
    public static final int CANTED = -1;
    /**
     * Armed {@link Underbarrel}'s own sight ({@code sight_rear} -> {@code sight_front} of its model, rest): the whole
     * list while armed. Path = its mount; zeros = its {@code ads.zeros}.
     */
    public static final int WEAPON = -2;
    public static final float CANT_DEG = 45, CANT_LIFT_MM = 40;
    /** Canted beyond this => the list already has a canted position. */
    static final float CANTED_MIN_DEG = 10;

    private Sights() {
    }

    /**
     * {@code path} null = iron sight. {@code cant}: deg, total roll of the sight about the bore (clockwise from
     * behind). {@code boreX}, {@code boreY}: mm, bore relative to the sight line in the sight's frame (x right, y up).
     * {@code zoom}: world FOV divisor incl. a raised magnifier; PiP => gun {@code ads.zoom} (magnification in the
     * picture, no magnifier). {@code ranged}: m, {@link Mount#range}.
     */
    public record Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                        float boreX, float boreY, List<Float> zeros, int zero,
                        float misalignmentYaw, float misalignmentPitch, Matrix4f eyeFrame, Matrix4f lensFrame,
                        float ranged, boolean nvgCompatible) {
        public Sight {
            eyeFrame = eyeFrame == null ? null : new Matrix4f(eyeFrame);
            lensFrame = lensFrame == null ? null : new Matrix4f(lensFrame);
        }
        @Override public Matrix4f eyeFrame() { return eyeFrame == null ? null : new Matrix4f(eyeFrame); }
        @Override public Matrix4f lensFrame() { return lensFrame == null ? null : new Matrix4f(lensFrame); }
        public Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                     float boreX, float boreY, List<Float> zeros, int zero,
                     float misalignmentYaw, float misalignmentPitch, Matrix4f eyeFrame, Matrix4f lensFrame) {
            this(path, channel, zoom, cant, pip, boreX, boreY, zeros, zero, misalignmentYaw, misalignmentPitch,
                    eyeFrame, lensFrame, 0, false);
        }
        public Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                     float boreX, float boreY, List<Float> zeros, int zero) {
            this(path, channel, zoom, cant, pip, boreX, boreY, zeros, zero, 0, 0, null, null);
        }
        public Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                     float boreX, float boreY, List<Float> zeros, int zero,
                     float misalignmentYaw, float misalignmentPitch) {
            this(path, channel, zoom, cant, pip, boreX, boreY, zeros, zero,
                    misalignmentYaw, misalignmentPitch, null, null);
        }
        /** Same line, zero steps {@code zeros} at {@code zero}, no ranged zero. */
        public Sight rezeroed(List<Float> zeros, int zero) {
            return new Sight(path, channel, zoom, cant, pip, boreX, boreY, zeros, zero, misalignmentYaw,
                    misalignmentPitch, eyeFrame, lensFrame, 0, nvgCompatible);
        }

        /** Zero range, m (= blocks). */
        public float zeroRange() {
            return ranged > 0 ? ranged : zeros.get(Math.min(zero, zeros.size() - 1));
        }

        /** Night vision down => no ADS through this sight. */
        public boolean nvgBlocked() {
            return pip && !nvgCompatible;
        }

        public float heightOverBore() {
            return (float) Math.hypot(boreX, boreY);
        }

        public boolean canted() {
            return path == null && channel == CANTED;
        }

        public boolean weapon() {
            return path != null && channel == WEAPON;
        }
    }

    public static List<Sight> list(GunDef gun, GunState s) {
        Sight weapon = weapon(gun, s);
        if (weapon != null) {
            return List.of(weapon);
        }
        List<Sight> out = new ArrayList<>(2);
        Mount mag = Tree.kind(s.attachments(), Slot.MAGNIFIER);
        float magnify = s.magnifier() && mag != null && mag.def().magnifier() != null
                ? mag.def().magnifier().zoom() : 1;
        walk(gun, s, gun.slots(), s.attachments(), new ArrayList<>(), magnify, out, gun.semanticRig(),
                gun.metresPerUnit(), new Matrix4f(), s.magnifier());
        if (out.isEmpty() || Tree.kind(s.attachments(), Slot.SIGHT) == null) {
            float[] bore = SightFrames.iron(gun, s);
            out.addFirst(new Sight(null, 0, gun.ads().zoom(), 0, false, bore[0], bore[1],
                    gun.ads().zeros(), s.ironZero(), 0, 0, ironLine(gun), null));
        }
        if (out.stream().noneMatch(x -> Math.abs(x.cant()) > CANTED_MIN_DEG)) {
            out.add(canted(gun, s));
        }
        return out;
    }

    /** {@link #CANTED} position; eye frame = iron line frame moved by {@link #cantedOffset}, rolled by the cant. */
    static Sight canted(GunDef gun, GunState s) {
        float[] d = cantedOffset(gun, s);
        Matrix4f eye = ironLine(gun).translate(d[0] / (1000 * gun.metresPerUnit()),
                d[1] / (1000 * gun.metresPerUnit()), 0).rotateZ((float) -Math.toRadians(CANT_DEG));
        return new Sight(null, CANTED, 1, CANT_DEG, false, 0, -d[2], gun.ads().zeros(), s.ironZero(), 0, 0, eye,
                null);
    }

    /** Canted line minus iron line, gun frame, mm {x, y}; [2] = canted line height over the bore, mm. */
    public static float[] cantedOffset(GunDef gun, GunState s) {
        float[] bore = SightFrames.iron(gun, s);
        float h = (float) Math.hypot(bore[0], bore[1]) + CANT_LIFT_MM;
        double c = Math.toRadians(CANT_DEG);
        return new float[]{(float) (h * Math.sin(c)) + bore[0], (float) (h * Math.cos(c)) + bore[1], h};
    }

    /** {@link #WEAPON} sight of the armed underbarrel; null => none armed or its model has no sight line. */
    @Nullable
    static Sight weapon(GunDef gun, GunState s) {
        List<Slot> path = Underbarrel.selected(s);
        Mount m = path == null ? null : Tree.mount(s.attachments(), path);
        SemanticRig rig = m == null ? null : m.def().semanticRig();
        if (rig == null || !rig.has(RigRole.SIGHT_REAR)) {
            return null;
        }
        Matrix4f mount = SightFrames.mount(gun, s, path);
        Matrix4f eye = new Matrix4f(mount).mul(ModelFrames.lineFrame(rig.require(RigRole.SIGHT_REAR)
                .referenceTransform(), rig.require(RigRole.SIGHT_FRONT).referenceTransform(), new Matrix4f()));
        float[] bore = SightFrames.boreOffset(gun, eye, new Matrix4f(mount).mul(rig.require(RigRole.MUZZLE)
                .referenceTransform()));
        GunDef.Ads ads = m.def().weapon().ads();
        return new Sight(path, WEAPON, ads.zoom(), 0, false, bore[0], bore[1], ads.zeros(), m.zero(), 0, 0, eye,
                null);
    }

    static Matrix4f ironLine(GunDef gun) {
        return ModelFrames.lineFrame(gun.semanticRig().require(RigRole.SIGHT_REAR).referenceTransform(),
                gun.semanticRig().require(RigRole.SIGHT_FRONT).referenceTransform(), new Matrix4f());
    }

    /** Magnifier toggle has an effect: magnifier slot or an integrated magnifier anywhere in the tree. */
    public static boolean magnifiable(GunState s) {
        Mount m = Tree.kind(s.attachments(), Slot.MAGNIFIER);
        return m != null && m.def().magnifier() != null || integrated(s.attachments());
    }

    private static boolean integrated(Map<Slot, Mount> level) {
        for (Mount m : level.values()) {
            if (m.def().magnifier() != null && m.def().magnifier().channel() != null || integrated(m.children())) {
                return true;
            }
        }
        return false;
    }

    /** Index of {@code s.sight()} in {@code l}; out of range => 0. */
    public static int index(List<Sight> l, GunState s) {
        return s.sight() < l.size() ? s.sight() : 0;
    }

    public static Sight active(GunDef gun, GunState s) {
        return SightGeometry.active(gun, s).selection();
    }

    /** Internal selection primitive; geometry resolution wraps this result without recursing through {@link #active}. */
    static Sight selected(GunDef gun, GunState s) {
        List<Sight> l = list(gun, s);
        return l.get(index(l, s));
    }

    /** {@code parentFrame}: parent model -> gun model space. */
    private static void walk(GunDef gun, GunState state, Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level,
                             List<Slot> path, float magnify, List<Sight> out, SemanticRig parentRig,
                             float parentMetresPerUnit, Matrix4f parentFrame, boolean magnifierUp) {
        for (Map.Entry<Slot, Mount> entry : level.entrySet()) {
            Slot slot = entry.getKey();
            Mount m = entry.getValue();
            GunDef.SlotDef sd = defs.get(slot);
            if (m == null || sd == null) {
                continue;
            }
            path.add(slot);
            AttachmentDef a = m.def();
            Matrix4f mount = SightFrames.mount(parentRig, parentMetresPerUnit, parentFrame, sd, slot, m,
                    magnifierUp);
            for (int channel = 0; channel < a.sightCount(); channel++) {
                AttachmentDef.Sight mode = a.sight(channel);
                if (!a.listed(mode, magnifierUp)) {
                    continue;
                }
                SemanticInterface frames = a.channel(mode);
                Matrix4f base = a.magnified(mode) ? new Matrix4f(mount).mul(a.magnifierUp(new Matrix4f())) : mount;
                Matrix4f eye = new Matrix4f(base).mul(frames.require(RigRole.SIGHT_EYE).referenceTransform());
                Matrix4f lens = new Matrix4f(base).mul(frames.require(RigRole.SIGHT_LENS).referenceTransform());
                float cant = SightFrames.cant(eye);
                float[] bore = SightFrames.offset(gun, eye, state);
                float zoom = mode.worldZoom(gun.ads().zoom())
                        * (!mode.pip() && path.size() == 1 && Slot.SIGHT.equals(a.slot()) && cant == 0 ? magnify : 1);
                out.add(new Sight(List.copyOf(path), channel, zoom, cant, mode.pip(), bore[0], bore[1], mode.zeros(),
                        m.zero(), mode.misalignmentYaw(), mode.misalignmentPitch(), eye, lens, m.range(),
                        mode.nvgCompatible()));
            }
            walk(gun, state, a.slots(), m.children(), path, magnify, out, a.semanticRig(),
                    a.metresPerUnit(parentMetresPerUnit), mount, magnifierUp);
            path.removeLast();
        }
    }
}
