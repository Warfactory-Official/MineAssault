package com.wf.mineassault.attach;

import com.wf.mineassault.client.view.ScopeMath;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.ModelAnchors;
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
                        float misalignmentYaw, float misalignmentPitch) {
        public Sight(@Nullable List<Slot> path, int channel, float zoom, float cant, boolean pip,
                     float boreX, float boreY, List<Float> zeros, int zero) {
            this(path, channel, zoom, cant, pip, boreX, boreY, zeros, zero, 0, 0);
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
        walk(gun, gun.slots(), s.attachments(), new ArrayList<>(), 0, 0, 0, magnify, out,
                gun.anchors(), new Matrix4f(), true);
        if (out.isEmpty() || !s.attachments().containsKey(Slot.SIGHT)) {
            float[] bore = gun.anchors() == null ? new float[]{0, -gun.ads().heightOverBore()}
                    : AnchorSightGeometry.iron(gun);
            out.addFirst(new Sight(null, 0, gun.ads().zoom(), 0, false, bore[0], bore[1],
                    gun.ads().zeros(), s.ironZero()));
        }
        return out;
    }

    /** Index of {@code s.sight()} in {@code l}; out of range => 0. */
    public static int index(List<Sight> l, GunState s) {
        return s.sight() < l.size() ? s.sight() : 0;
    }

    public static Sight active(GunDef gun, GunState s) {
        List<Sight> l = list(gun, s);
        return l.get(index(l, s));
    }

    /**
     * {@code defs}: slot definitions of this level (gun's, then the parent attachment's). {@code gx, gy}: parent mount
     * base above the bore, gun frame, mm; {@code cant}: roll so far, deg. Slot height runs along its own cant.
     */
    private static void walk(GunDef gun, Map<Slot, GunDef.SlotDef> defs, Map<Slot, Mount> level, List<Slot> path,
                             float gx, float gy, float cant, float magnify, List<Sight> out,
                             @Nullable ModelAnchors parentAnchors, Matrix4f parentFrame, boolean top) {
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
            Matrix4f mount = parentAnchors == null ? null
                    : AnchorSightGeometry.mount(gun, parentAnchors, parentFrame, sd, pl, m, a.anchors(), top);
            for (int channel = 0; channel < a.sightCount(); channel++) {
                AttachmentDef.Sight mode = a.sight(channel);
                if (gun.anchors() != null && (a.anchors() == null || mount == null)) {
                    throw new IllegalStateException("baked gun " + gun.id() + " has an unanchored sight " + a.id());
                }
                float modeCant = c;
                float dx = 0, dy = 0;
                if (!a.alternateSights().isEmpty()) {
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
                    float[] baked = !a.alternateSights().isEmpty()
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
                        mode.misalignmentYaw(), mode.misalignmentPitch()));
            }
            walk(gun, a.slots(), m.children(), path, x, y, c, magnify, out, a.anchors(),
                    mount == null ? parentFrame : mount, false);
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
}
