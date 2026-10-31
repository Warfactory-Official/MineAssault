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
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Shot exit through fitted attachment trees. */
public final class Muzzles {
    private Muzzles() {
    }

    /**
     * Fitted attachment whose MUZZLE is the shot exit: a semantic {@code barrel}-kind part or suppressor; a qualifying
     * descendant beats its ancestor, siblings in {@link Slot} order. Null => the gun's own muzzle.
     */
    @Nullable
    public static List<Slot> muzzlePath(GunDef gun, Map<Slot, Mount> tree) {
        List<Slot> path = new ArrayList<>(2);
        return muzzlePath(gun.slots(), tree, path) ? List.copyOf(path) : null;
    }

    private static boolean muzzlePath(Map<Slot, GunDef.SlotDef> definitions, Map<Slot, Mount> level,
                                      List<Slot> path) {
        for (Map.Entry<Slot, Mount> entry : level.entrySet()) {
            Slot slot = entry.getKey();
            Mount fitted = entry.getValue();
            if (fitted == null || !definitions.containsKey(slot)) continue;
            path.add(slot);
            if (muzzlePath(fitted.def().slots(), fitted.children(), path)) return true;
            SemanticRig rig = fitted.def().semanticRig();
            if (rig != null && rig.has(RigRole.MUZZLE) && (Slot.BARREL.equals(fitted.def().slot()) || fitted.def().suppressor())) {
                return true;
            }
            path.removeLast();
        }
        return false;
    }

    /** {@link #muzzlePath} exit in canonical gun model space (reference pose); null => gun's own MUZZLE. */
    @Nullable
    public static Matrix4f effectiveMuzzle(GunDef gun, Map<Slot, Mount> tree, Matrix4f out) {
        if (gun.semanticRig() == null) return null;
        List<Slot> exit = muzzlePath(gun, tree);
        if (exit == null) return null;
        SemanticRig parent = gun.semanticRig();
        float parentMetresPerUnit = gun.metresPerUnit();
        Map<Slot, GunDef.SlotDef> definitions = gun.slots();
        Map<Slot, Mount> level = tree;
        out.identity();
        Matrix4f socket = new Matrix4f(), inverse = new Matrix4f(), step = new Matrix4f();
        AttachmentDef child = null;
        for (Slot slot : exit) {
            Mount fitted = level.get(slot);
            GunDef.SlotDef definition = definitions.get(slot);
            child = fitted.def();
            if (parent == null || child.semanticRig() == null || !child.semanticRig().has(RigRole.MOUNT)) {
                throw new IllegalStateException(gun.id() + ": muzzle exit " + exit + " crosses a non-semantic mount");
            }
            if (definition.rail() == null) {
                Matrix4f fixed = SemanticMount.socket(parent, slot.key());
                if (fixed == null) throw new IllegalStateException(gun.id() + ": missing mount_socket " + slot.key());
                socket.set(fixed);
            } else {
                SemanticInterface rail = parent.interfaceById(definition.rail());
                if (rail == null) throw new IllegalStateException(gun.id() + ": missing semantic rail " + definition.rail());
                SemanticMount.railFrame(rail, fitted.notch() * GunDef.Rail.PITCH_MM, parentMetresPerUnit, socket);
            }
            out.mul(SemanticMount.attach(socket, child.semanticRig().require(RigRole.MOUNT).referenceTransform(),
                    parentMetresPerUnit, child.metresPerUnit(parentMetresPerUnit), step, inverse));
            parent = child.semanticRig();
            parentMetresPerUnit = child.metresPerUnit(parentMetresPerUnit);
            definitions = child.slots();
            level = fitted.children();
        }
        return out.mul(child.semanticRig().require(RigRole.MUZZLE).referenceTransform());
    }
}
