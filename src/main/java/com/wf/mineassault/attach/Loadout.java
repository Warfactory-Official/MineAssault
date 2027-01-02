package com.wf.mineassault.attach;

import com.wf.mineassault.aim.Recoil;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Pure edits of a gun's attachments and sight settings; each re-checks fit and leaves tree-derived state
 * ({@code magnifier}, {@code under}, {@code light}, {@code laserOff}) consistent. Item sourcing and give-back stay with
 * the caller.
 */
public final class Loadout {
    /** Null refusal => {@code state} applied. */
    public record Result(@Nullable GunState state, @Nullable Fit.Refusal refusal) {
    }

    private Loadout() {
    }

    public static Result ok(GunState s) {
        return new Result(s, null);
    }

    public static Result no(Fit.Refusal r) {
        return new Result(null, r);
    }

    /** {@code m} at {@code path}; its notch is kept only on a rail slot. */
    public static Result attach(GunDef def, GunState s, List<Slot> path, Mount m) {
        if (path.isEmpty()) {
            return no(Fit.Refusal.NO_ITEM);
        }
        Fit.Refusal why = Fit.check(def, s.attachments(), path, m.def(), m.notch(), false);
        if (why != null) {
            return no(why);
        }
        Mount placed = Tree.slot(def, s.attachments(), path).rail() == null ? m.withNotch(0) : m;
        return ok(s.withAttachments(Tree.with(s.attachments(), path, placed)));
    }

    /** Mount and everything on it removed. */
    public static Result detach(GunDef def, GunState s, List<Slot> path) {
        if (mountAt(s, path) == null) {
            return no(Fit.Refusal.EMPTY);
        }
        GunState out = s.withAttachments(Tree.with(s.attachments(), path, null));
        out = Sights.magnifiable(out) ? out : out.withMagnifier(false);
        out = Underbarrel.path(out.attachments()) != null ? out : out.withUnder(false);
        return ok(WeaponLight.fitted(def, out) ? out : out.withLight(false).withLaserOff(false));
    }

    public static Result slide(GunDef def, GunState s, List<Slot> path, int notch) {
        Mount m = mountAt(s, path);
        if (m == null) {
            return no(Fit.Refusal.EMPTY);
        }
        if (Tree.slot(def, s.attachments(), path).rail() == null) {
            return no(Fit.Refusal.NOT_RAIL);
        }
        Fit.Refusal why = Fit.check(def, s.attachments(), path, m.def(), notch, true);
        return why != null ? no(why) : ok(s.withTree(Tree.with(s.attachments(), path, m.withNotch(notch))));
    }

    public static Result sight(GunDef def, GunState s, int index) {
        return index >= 0 && index < Sights.list(def, s).size() ? ok(s.withSight(index)) : no(Fit.Refusal.NO_SIGHT);
    }

    /** {@code path} empty = iron sight. */
    public static Result zero(GunDef def, GunState s, List<Slot> path, int zero) {
        if (path.isEmpty()) {
            return zero >= 0 && zero < def.ads().zeros().size() ? ok(s.withIronZero(zero)) : no(Fit.Refusal.NO_ZERO);
        }
        Mount m = Tree.mount(s.attachments(), path);
        AttachmentDef.Sight sight = m == null ? null : m.def().sight();
        List<Float> zeros = m != null && m.def().weapon() != null ? m.def().weapon().ads().zeros()
                : sight == null ? null : sight.zeros();
        if (zeros == null) {
            return no(Fit.Refusal.NO_SIGHT);
        }
        if (zero < 0 || zero >= zeros.size()) {
            return no(Fit.Refusal.NO_ZERO);
        }
        return ok(s.withTree(Tree.with(s.attachments(), path, m.withZero(zero))));
    }

    /** Active rangefinder of the mount at {@code path}; {@code metres} in {@code [1, maxRange]}. */
    public static Result range(GunState s, List<Slot> path, int metres) {
        Mount m = mountAt(s, path);
        AttachmentDef.Rangefinder r = m == null ? null : m.def().rangefinder();
        if (r == null || !r.active() || metres < 1 || metres > r.maxRange()) {
            return no(Fit.Refusal.NO_RANGEFINDER);
        }
        return ok(s.withTree(Tree.with(s.attachments(), path, m.withRange(metres))));
    }

    public static Result sensor(GunState s, List<Slot> path, int sensor) {
        Mount m = mountAt(s, path);
        if (m == null || sensor < 0 || sensor >= m.def().sensorModes()) {
            return no(Fit.Refusal.NO_SENSOR);
        }
        return ok(s.withTree(Tree.with(s.attachments(), path, m.withSensor(sensor))));
    }

    public static Result magnifier(GunState s, boolean up) {
        return Sights.magnifiable(s) ? ok(s.withMagnifier(up)) : no(Fit.Refusal.NO_MAGNIFIER);
    }

    public static Result light(GunDef def, GunState s, boolean on, boolean laserOff) {
        return WeaponLight.fitted(def, s) ? ok(s.withLight(on).withLaserOff(laserOff)) : no(Fit.Refusal.NO_LIGHT);
    }

    public static Result under(GunState s, boolean armed) {
        return !armed || Underbarrel.path(s.attachments()) != null ? ok(s.withUnder(armed))
                : no(Fit.Refusal.NO_WEAPON);
    }

    public static Result grip(GunDef def, GunState s, boolean oneHand) {
        return !oneHand || Recoil.oneHandAllowed(def) ? ok(s.withOneHand(oneHand)) : no(Fit.Refusal.TWO_HANDED);
    }

    public static Result relief(GunDef def, GunState s, List<Slot> path, int notch) {
        for (Sights.Sight x : Sights.list(def, s)) {
            EyeRelief e = path.equals(x.path()) ? EyeRelief.of(def, s, x) : null;
            if (e != null) {
                return notch >= e.min() && notch <= e.max()
                        ? ok(s.withTree(Tree.with(s.attachments(), path, Tree.mount(s.attachments(), path).withRelief(notch))))
                        : no(Fit.Refusal.EYE_RANGE);
            }
        }
        return no(Fit.Refusal.NO_SIGHT);
    }

    public static Result cheek(GunDef def, GunState s, int notch) {
        return notch >= 0 && notch < def.cheekNotches() ? ok(s.withCheek(notch)) : no(Fit.Refusal.RAIL_RANGE);
    }

    @Nullable
    private static Mount mountAt(GunState s, List<Slot> path) {
        return path.isEmpty() ? null : Tree.mount(s.attachments(), path);
    }
}
