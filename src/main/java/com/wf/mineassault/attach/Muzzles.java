package com.wf.mineassault.attach;

import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticRig;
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
        return out.set(MountChain.frame(gun, tree, true, exit))
                .mul(Tree.mount(tree, exit).def().semanticRig().require(RigRole.MUZZLE).referenceTransform());
    }
}
