package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticMount;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Whether an attachment may sit at a path (and rail notch); both sides. */
public final class Fit {
    public enum Refusal {
        NO_GUN, BUSY, BLOCKED, NO_SLOT, OCCUPIED, EMPTY, NOT_ACCEPTED, NO_ITEM, NOT_RAIL, RAIL_RANGE, RAIL_FACE,
        RAIL_OVERLAP, NO_SIGHT, NO_ZERO, NO_MAGNIFIER, NO_INTERFACE, NO_SENSOR, NO_RANGEFINDER, NO_LIGHT, NO_WEAPON,
        EXCLUDED, TWO_HANDED
    }

    /** Sight body rear ahead of {@link GunDef#railEyeMm}, mm. */
    public static final float FACE_CLEARANCE_MM = 30;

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
        Slot self = path.getLast();
        Mount parent = path.size() == 1 ? null : Tree.mount(tree, path.subList(0, path.size() - 1));
        Map<Slot, Mount> siblings = parent == null ? tree : parent.children();
        Map<Slot, GunDef.SlotDef> siblingSlots = parent == null ? gun.slots() : parent.def().slots();
        for (Slot other : siblings.keySet()) {
            GunDef.SlotDef od = siblingSlots.get(other);
            if (!other.equals(self) && (sd.excludes().contains(other) || od != null && od.excludes().contains(self))) {
                return Refusal.EXCLUDED;
            }
        }
        SemanticRig parentRig = MountChain.rig(gun, tree, path.subList(0, path.size() - 1));
        String interfaceId = sd.rail() == null ? path.getLast().key() : sd.rail();
        SemanticInterface parentInterface = parentRig.interfaceById(interfaceId);
        boolean resolved = sd.rail() == null
                ? parentInterface != null && parentInterface.get(RigRole.MOUNT_SOCKET) != null
                : parentInterface != null && parentInterface.get(RigRole.RAIL_START) != null
                && parentInterface.get(RigRole.RAIL_END) != null;
        if (!resolved || sd.rail() != null && !a.semanticRig().has(RigRole.MOUNT_END)) {
            return Refusal.NO_INTERFACE;
        }
        if (sd.rail() == null) {
            return null;
        }
        float railLength = railLengthMm(gun, tree, path);
        float host = Tree.metresPerUnit(gun, tree, path.subList(0, path.size() - 1));
        float footprint = a.mountingFootprintMm(host);
        float from = notch * GunDef.Rail.PITCH_MM;
        if (notch < 0 || from + footprint > railLength + 1e-3F) {
            return Refusal.RAIL_RANGE;
        }
        Float eye = path.size() == 1 ? gun.railEyeMm(sd.rail()) : null;
        if (eye != null && a.sight() != null && from - a.mountRearMm(host) < eye + FACE_CLEARANCE_MM - 1e-3F) {
            return Refusal.RAIL_FACE;
        }
        for (Map.Entry<Slot, Mount> e : siblings.entrySet()) {
            GunDef.SlotDef other = siblingSlots.get(e.getKey());
            if (e.getKey().equals(self) || other == null || !sd.rail().equals(other.rail())) {
                continue;
            }
            float oFrom = e.getValue().notch() * GunDef.Rail.PITCH_MM;
            if (from < oFrom + e.getValue().def().mountingFootprintMm(host) && oFrom < from + footprint) {
                return Refusal.RAIL_OVERLAP;
            }
        }
        return null;
    }

    /** Fitting notch nearest the rail {@code seat} (gun-level rail), else {@link #firstNotch}; -1 none. */
    public static int seatNotch(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, AttachmentDef a) {
        GunDef.SlotDef sd = Tree.slot(gun, tree, path);
        Float seat = sd == null || sd.rail() == null || path.size() != 1 || !gun.rails().containsKey(sd.rail()) ? null
                : gun.rails().get(sd.rail()).seat();
        if (seat == null) {
            return firstNotch(gun, tree, path, a);
        }
        int n = gun.railNotches(sd.rail());
        int best = -1;
        for (int k = 0; k < n; k++) {
            if (check(gun, tree, path, a, k, false) == null && (best < 0
                    || Math.abs(k * GunDef.Rail.PITCH_MM - seat) < Math.abs(best * GunDef.Rail.PITCH_MM - seat))) {
                best = k;
            }
        }
        return best;
    }

    /** Lowest notch where {@code a} fits at {@code path}; -1 none. Off-rail => 0 when it fits. */
    public static int firstNotch(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, AttachmentDef a) {
        GunDef.SlotDef sd = Tree.slot(gun, tree, path);
        int n = sd == null || sd.rail() == null ? 1 : railNotches(gun, tree, path);
        for (int k = 0; k < n; k++) {
            if (check(gun, tree, path, a, k, false) == null) {
                return k;
            }
        }
        return -1;
    }

    /** Length of the rail slot {@code path} sits on (gun's or its parent attachment's), mm. */
    public static float railLengthMm(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        List<Slot> parent = path.subList(0, path.size() - 1);
        return SemanticMount.railLengthMm(MountChain.rig(gun, tree, parent).interfaceById(Tree.slot(gun, tree, path).rail()),
                Tree.metresPerUnit(gun, tree, parent));
    }

    public static int railNotches(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        return Math.max(1, (int) Math.floor(railLengthMm(gun, tree, path) / GunDef.Rail.PITCH_MM + 1e-4) + 1);
    }
}
