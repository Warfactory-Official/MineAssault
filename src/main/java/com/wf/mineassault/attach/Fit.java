package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.anim.RigRole;
import com.wf.mineassault.anim.SemanticInterface;
import com.wf.mineassault.anim.SemanticMount;
import com.wf.mineassault.anim.SemanticRig;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/** Whether an attachment may sit at a path (and rail notch); both sides. */
public final class Fit {
    public enum Refusal {
        NO_GUN, BUSY, BLOCKED, NO_SLOT, OCCUPIED, EMPTY, NOT_ACCEPTED, NO_ITEM, NOT_RAIL, RAIL_RANGE, RAIL_OVERLAP,
        NO_SIGHT, NO_ZERO, NO_MAGNIFIER, NO_INTERFACE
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
        SemanticRig parentRig = parentRig(gun, tree, path);
        if (parentRig != null) {
            String interfaceId = sd.rail() == null ? path.getLast().key() : sd.rail();
            SemanticInterface parentInterface = parentRig.interfaceById(interfaceId);
            boolean resolved = sd.rail() == null
                    ? parentInterface != null && parentInterface.get(RigRole.MOUNT_SOCKET) != null
                    : parentInterface != null && parentInterface.get(RigRole.RAIL_START) != null
                    && parentInterface.get(RigRole.RAIL_END) != null;
            if (!resolved || a.semanticRig() == null || !a.semanticRig().has(RigRole.MOUNT)) {
                return Refusal.NO_INTERFACE;
            }
        }
        if (sd.rail() == null) {
            return null;
        }
        float railLength = railLengthMm(gun, tree, path, sd.rail());
        float footprint = a.mountingFootprintMm();
        float from = notch * GunDef.Rail.PITCH_MM;
        if (notch < 0 || from + footprint > railLength + 1e-3F) {
            return Refusal.RAIL_RANGE;
        }
        Slot self = path.getFirst();
        for (Map.Entry<Slot, Mount> e : tree.entrySet()) {
            GunDef.SlotDef other = gun.slots().get(e.getKey());
            if (e.getKey() == self || other == null || !sd.rail().equals(other.rail())) {
                continue;
            }
            float oFrom = e.getValue().notch() * GunDef.Rail.PITCH_MM;
            if (from < oFrom + e.getValue().def().mountingFootprintMm() && oFrom < from + footprint) {
                return Refusal.RAIL_OVERLAP;
            }
        }
        return null;
    }

    /** Lowest notch where {@code a} fits at {@code path}; -1 none. Off-rail => 0 when it fits. */
    public static int firstNotch(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, AttachmentDef a) {
        GunDef.SlotDef sd = Tree.slot(gun, tree, path);
        int n = sd == null || sd.rail() == null ? 1
                : Math.max(1, (int) Math.floor(railLengthMm(gun, tree, path, sd.rail()) / GunDef.Rail.PITCH_MM
                + 1e-4) + 1);
        for (int k = 0; k < n; k++) {
            if (check(gun, tree, path, a, k, false) == null) {
                return k;
            }
        }
        return -1;
    }

    @Nullable
    private static SemanticRig parentRig(GunDef gun, Map<Slot, Mount> tree, List<Slot> path) {
        if (path.size() == 1) return gun.semanticRig();
        Mount parent = Tree.mount(tree, path.subList(0, path.size() - 1));
        return parent == null ? null : parent.def().semanticRig();
    }

    private static float railLengthMm(GunDef gun, Map<Slot, Mount> tree, List<Slot> path, String railId) {
        if (path.size() == 1) return gun.railLengthMm(railId);
        Mount parent = Tree.mount(tree, path.subList(0, path.size() - 1));
        if (parent != null && parent.def().semanticRig() != null) {
            SemanticInterface rail = parent.def().semanticRig().interfaceById(railId);
            if (rail != null) {
                return SemanticMount.railLengthMm(rail, parent.def().metresPerUnit());
            }
        }
        GunDef.Rail legacyRail = gun.rails().get(railId);
        return legacyRail == null ? 0 : legacyRail.length();
    }
}
