package com.wf.mineassault.attach;

import com.wf.mineassault.client.view.ScopeMath;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.ModelAnchors;
import com.wf.mineassault.anim.RigRole;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sights the mounted tree offers, both sides: iron (no top-level {@code sight} mount, or no mounted sight at all)
 * first, then every mounted sight depth first, slots in {@link Slot} order. Never empty.
 */
public final class Sights {
    private Sights() {
    }

    /**
     * {@code path} null = iron sight. {@code cant}: deg, total roll of the sight about the bore (clockwise from
     * behind). {@code boreX}, {@code boreY}: mm, bore relative to the sight line in the sight's frame (x right, y up).
     * {@code zoom}: world FOV divisor incl. a raised magnifier; PiP => gun {@code ads.zoom} (magnification in the
     * picture, no magnifier).
     */
    public record Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                        float boreX, float boreY, List<Float> zeros, int zero,
                        float misalignmentYaw, float misalignmentPitch, Matrix4f eyeFrame, Matrix4f lensFrame) {
        public Sight {
            eyeFrame = eyeFrame == null ? null : new Matrix4f(eyeFrame);
            lensFrame = lensFrame == null ? null : new Matrix4f(lensFrame);
        }
        @Override public Matrix4f eyeFrame() { return eyeFrame == null ? null : new Matrix4f(eyeFrame); }
        @Override public Matrix4f lensFrame() { return lensFrame == null ? null : new Matrix4f(lensFrame); }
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
        /** Zero range, m (= blocks). */
        public float zeroRange() {
            return zeros.get(Math.min(zero, zeros.size() - 1));
        }

        public float heightOverBore() {
            return (float) Math.hypot(boreX, boreY);
        }
    }

    public static List<Sight> list(GunDef gun, GunState s) {
        List<Sight> out = new ArrayList<>(2);
        Mount mag = s.attachments().get(Slot.MAGNIFIER);
        float magnify = s.magnifier() && mag != null && mag.def().magnifier() != null
                ? mag.def().magnifier().zoom() : 1;
        walk(gun, s, gun.slots(), s.attachments(), new ArrayList<>(), 0, 0, 0, magnify, out,
                gun.anchors(), gun.semanticRig(), gun.metresPerUnit(), new Matrix4f(), true, s.magnifier());
        if (out.isEmpty() || !s.attachments().containsKey(Slot.SIGHT)) {
            float[] bore = gun.anchors() == null ? new float[]{0, -gun.ads().heightOverBore()}
                    : AnchorSightGeometry.iron(gun, s);
            Matrix4f eye = null;
            if (gun.semanticRig() != null && gun.semanticRig().has(RigRole.SIGHT_REAR)
                    && gun.semanticRig().has(RigRole.SIGHT_FRONT)) {
                eye = ModelAnchors.lineFrame(gun.semanticRig().require(RigRole.SIGHT_REAR).referenceTransform(),
                        gun.semanticRig().require(RigRole.SIGHT_FRONT).referenceTransform(), new Matrix4f());
            } else if (gun.anchors() != null && gun.anchors().has("sight_rear")
                    && gun.anchors().has("sight_front")) {
                eye = ModelAnchors.lineFrame(gun.anchors().require("sight_rear"),
                        gun.anchors().require("sight_front"), new Matrix4f());
            }
            out.addFirst(new Sight(null, 0, gun.ads().zoom(), 0, false, bore[0], bore[1],
                    gun.ads().zeros(), s.ironZero(), 0, 0, eye, null));
        }
        return out;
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

    /**
     * {@code defs}: slot definitions of this level (gun's, then the parent attachment's). {@code gx, gy}: parent mount
     * base above the bore, gun frame, mm; {@code cant}: roll so far, deg. Slot height runs along its own cant.
     */
    private static void walk(GunDef gun, GunState state, Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level,
                             List<Slot> path,
                             float gx, float gy, float cant, float magnify, List<Sight> out,
                             @Nullable ModelAnchors parentAnchors,
                             @Nullable com.wf.mineassault.anim.SemanticRig parentSemantic,
                             float parentMetresPerUnit, Matrix4f parentFrame, boolean top, boolean magnifierUp) {
        for (Slot slot : Slot.values()) {
            Mount m = level.get(slot);
            GunDef.SlotDef sd = defs.get(slot);
            if (m == null || sd == null) {
                continue;
            }
            path.add(slot);
            float h = height(gun, sd, path.size() == 1);
            float c = cant + sd.cant();
            double r = Math.toRadians(c);
            float x = gx + (float) (h * Math.sin(r));
            float y = gy + (float) (h * Math.cos(r));
            AttachmentDef a = m.def();
            GunDef.Placement pl = sd.placement().get(a.id());
            Matrix4f mount = parentAnchors == null && parentSemantic == null ? null
                    : AnchorSightGeometry.mount(gun, parentSemantic, parentMetresPerUnit, parentFrame, sd, slot, m,
                    a.semanticRig(), parentAnchors, a.anchors(), pl, top, magnifierUp);
            for (int channel = 0; channel < a.sightCount(); channel++) {
                AttachmentDef.Sight mode = a.sight(channel);
                if (gun.anchors() != null && (a.anchors() == null || mount == null)) {
                    throw new IllegalStateException("baked gun " + gun.id() + " has an unanchored sight " + a.id());
                }
                float modeCant = c;
                float dx = 0, dy = 0;
                Matrix4f channelEye = channelEye(a, mode);
                Matrix4f channelLens = channelLens(a, mode);
                if (channelEye != null) {
                    modeCant += (float) -Math.toDegrees(Math.atan2(channelEye.m01(), channelEye.m00()));
                    Matrix4f primaryEye = channelEye(a, a.sight());
                    if (primaryEye != null) {
                        Vector3f p = channelEye.getTranslation(new Vector3f())
                                .sub(primaryEye.getTranslation(new Vector3f()));
                        float mm = 1000 * gun.metresPerUnit();
                        dx = p.x * mm;
                        dy = p.y * mm;
                    }
                // Migration fallback for unannotated optics loaded from legacy sight hints.
                } else if (!a.alternateSights().isEmpty() && mode.aimNode() != null && a.anchors() != null) {
                    Matrix4f eye = a.anchors().require(mode.aimNode());
                    modeCant += (float) -Math.toDegrees(Math.atan2(eye.m01(), eye.m00()));
                    Vector3f p = eye.getTranslation(new Vector3f()).sub(a.anchors().point(a.sight().aimNode()));
                    float mm = 1000 * gun.metresPerUnit();
                    dx = p.x * mm;
                    dy = p.y * mm;
                }
                double rc = Math.toRadians(modeCant);
                float sx = x + dx + (float) (mode.height() * Math.sin(rc));
                float sy = y + dy + (float) (mode.height() * Math.cos(rc));
                // Bore - sight line = (-sx, -sy), gun frame; sight frame = gun frame rolled by c.
                float bx = (float) (-sx * Math.cos(rc) + sy * Math.sin(rc));
                float by = (float) (-sx * Math.sin(rc) - sy * Math.cos(rc));
                if (gun.anchors() != null && a.anchors() != null && mount != null) {
                    float[] baked = channelEye != null
                            ? AnchorSightGeometry.mounted(gun, state, channelEye, mount)
                            : !a.alternateSights().isEmpty()
                            ? AnchorSightGeometry.offset(gun,
                                    new Matrix4f(mount).mul(a.anchors().require(mode.aimNode())))
                            : AnchorSightGeometry.mounted(gun, a.anchors(), mount);
                    bx = baked[0];
                    by = baked[1];
                }
                boolean pip = ScopeMath.pip(mode);
                float zoom = ScopeMath.worldZoom(gun.ads().zoom(), mode)
                        * (!pip && path.size() == 1 && slot == Slot.SIGHT && modeCant == 0 ? magnify : 1);
                out.add(new Sight(List.copyOf(path), channel, zoom, modeCant, pip, bx, by, mode.zeros(), m.zero(),
                        mode.misalignmentYaw(), mode.misalignmentPitch(),
                        channelEye == null ? null : mount == null ? channelEye : new Matrix4f(mount).mul(channelEye),
                        channelLens == null ? null : mount == null ? channelLens : new Matrix4f(mount).mul(channelLens)));
            }
            walk(gun, state, a.slots(), m.children(), path, x, y, c, magnify, out, a.anchors(), a.semanticRig(),
                    a.metresPerUnit(), mount == null ? parentFrame : mount, false, magnifierUp);
            path.removeLast();
        }
    }

    /** Mount base above the parent's, mm: explicit, else rail top, else (gun level) the iron sight line. */
    static float height(GunDef gun, GunDef.SlotDef sd, boolean top) {
        if (sd.height() != null) {
            return sd.height();
        }
        if (sd.rail() != null) {
            return gun.rails().get(sd.rail()).height();
        }
        return top ? gun.ads().heightOverBore() : 0;
    }

    private static Matrix4f channelEye(AttachmentDef attachment, AttachmentDef.Sight channel) {
        if (channel == null) return null;
        if (channel.channelId() != null && attachment.semanticRig() != null) {
            var frames = attachment.semanticRig().interfaceById(channel.channelId());
            if (frames != null) return frames.require(RigRole.SIGHT_EYE).referenceTransform();
        }
        return null;
    }

    private static Matrix4f channelLens(AttachmentDef attachment, AttachmentDef.Sight channel) {
        if (channel == null) return null;
        if (channel.channelId() != null && attachment.semanticRig() != null) {
            var frames = attachment.semanticRig().interfaceById(channel.channelId());
            if (frames != null) return frames.require(RigRole.SIGHT_LENS).referenceTransform();
        }
        return null;
    }
}
