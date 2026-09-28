package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Whether an attachment may sit at a path (and rail notch); both sides. */
public final class Fit {
    public enum Refusal {
        NO_GUN, BUSY, BLOCKED, NO_SLOT, OCCUPIED, EMPTY, NOT_ACCEPTED, NO_ITEM, NOT_RAIL, RAIL_RANGE, RAIL_OVERLAP,
        NO_SIGHT, NO_ZERO, NO_MAGNIFIER
    }

    private Fit() {
    }

    /**
     * Null => {@code a} fits at {@code path}, notch {@code notch} (ignored off-rail). {@code moving}: the mount already
     * at {@code path} is the one being placed (slide): occupancy + overlap with itself ignored.
     */
    @Nullable
    public static Refusal check(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, AttachmentDef a, int notch,
                                boolean moving) {
        GunDef.SlotDef sd = Tree.slot(gun, tree, path);
        if (sd == null) {
            return Refusal.NO_SLOT;
        }
        if (!moving && Tree.mount(tree, path) != null) {
            return Refusal.OCCUPIED;
        }
        if (!sd.accepts().contains(a.id())) {
            return Refusal.NOT_ACCEPTED;
        }
        if (sd.rail() == null) {
            return null;
        }
        GunDef.Rail rail = gun.rails().get(sd.rail());
        float from = notch * GunDef.Rail.PITCH_MM;
        if (notch < 0 || from + a.mountLength() > rail.length() + 1e-3F) {
            return Refusal.RAIL_RANGE;
        }
        Slot self = path.getFirst();
        for (Map.Entry<Slot, Mount> e : tree.entrySet()) {
            GunDef.SlotDef other = gun.slots().get(e.getKey());
            if (e.getKey() == self || other == null || !sd.rail().equals(other.rail())) {
                continue;
            }
            float oFrom = e.getValue().notch() * GunDef.Rail.PITCH_MM;
            if (from < oFrom + e.getValue().def().mountLength() && oFrom < from + a.mountLength()) {
                return Refusal.RAIL_OVERLAP;
            }
        }
        return null;
    }

    /** Lowest notch where {@code a} fits at {@code path}; -1 none. Off-rail => 0 when it fits. */
    public static int firstNotch(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, AttachmentDef a) {
        GunDef.SlotDef sd = Tree.slot(gun, tree, path);
        int n = sd == null || sd.rail() == null ? 1 : gun.rails().get(sd.rail()).notches();
        for (int k = 0; k < n; k++) {
            if (check(gun, tree, path, a, k, false) == null) {
                return k;
            }
        }
        return -1;
    }
}
