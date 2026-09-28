package com.wf.mineassault.attach;

import com.wf.mineassault.client.view.ScopeMath;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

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
    public record Sight(@Nullable List<Slot> path, float zoom, float cant, boolean pip, float boreX, float boreY,
                        List<Float> zeros, int zero) {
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
        walk(gun, gun.slots(), s.attachments(), new ArrayList<>(), 0, 0, 0, magnify, out);
        if (out.isEmpty() || !s.attachments().containsKey(Slot.SIGHT)) {
            out.addFirst(new Sight(null, gun.ads().zoom(), 0, false, 0, -gun.ads().heightOverBore(),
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
                             float gx, float gy, float cant, float magnify, List<Sight> out) {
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
            if (a.sight() != null) {
                double rc = Math.toRadians(c);
                float sx = x + (float) (a.sight().height() * Math.sin(rc));
                float sy = y + (float) (a.sight().height() * Math.cos(rc));
                // Bore - sight line = (-sx, -sy), gun frame; sight frame = gun frame rolled by c.
                float bx = (float) (-sx * Math.cos(rc) + sy * Math.sin(rc));
                float by = (float) (-sx * Math.sin(rc) - sy * Math.cos(rc));
                boolean pip = ScopeMath.pip(a.sight());
                float zoom = ScopeMath.worldZoom(gun.ads().zoom(), a.sight())
                        * (!pip && path.size() == 1 && slot == Slot.SIGHT && c == 0 ? magnify : 1);
                out.add(new Sight(List.copyOf(path), zoom, c, pip, bx, by, a.sight().zeros(), m.zero()));
            }
            walk(gun, a.slots(), m.children(), path, x, y, c, magnify, out);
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
