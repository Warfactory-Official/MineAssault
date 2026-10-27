package com.wf.mineassault.anim;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Seating relationship between independently authored models with independent model-unit scales. */
public final class SemanticMount {
    private SemanticMount() {
    }

    public static boolean canSeat(@Nullable SemanticRig gun, @Nullable SemanticRig magazine) {
        return gun != null && magazine != null && gun.has(RigRole.MAG_SOCKET) && magazine.has(RigRole.MOUNT);
    }

    /**
     * Magazine model -> gun model:
     * {@code gunSocket × S(magazineMetresPerUnit / gunMetresPerUnit) × inverse(magazineMount)}.
     */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, float parentMetresPerUnit,
                                float childMetresPerUnit, Matrix4f out) {
        return seat(gunSocket, magazineMount, parentMetresPerUnit, childMetresPerUnit, out, new Matrix4f());
    }

    /** Allocation-free unit-aware path; {@code inverseScratch} must be distinct from {@code out}. */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, float parentMetresPerUnit,
                                float childMetresPerUnit, Matrix4f out, Matrix4f inverseScratch) {
        float childToParent = unitsRatio(parentMetresPerUnit, childMetresPerUnit);
        magazineMount.invertAffine(inverseScratch);
        return out.set(gunSocket).scale(childToParent).mul(inverseScratch);
    }

    /** Attachment model -> parent model, converting child model units to parent model units. */
    public static Matrix4f attach(Matrix4fc parentSocket, Matrix4fc attachmentMount, float parentMetresPerUnit,
                                 float childMetresPerUnit, Matrix4f out, Matrix4f inverseScratch) {
        return seat(parentSocket, attachmentMount, parentMetresPerUnit, childMetresPerUnit, out, inverseScratch);
    }

    private static float unitsRatio(float parentMetresPerUnit, float childMetresPerUnit) {
        if (!(parentMetresPerUnit > 0) || !Float.isFinite(parentMetresPerUnit)
                || !(childMetresPerUnit > 0) || !Float.isFinite(childMetresPerUnit)) {
            throw new IllegalArgumentException("model metres-per-unit values must be positive and finite");
        }
        float ratio = childMetresPerUnit / parentMetresPerUnit;
        if (!(ratio > 0) || !Float.isFinite(ratio)) {
            throw new IllegalArgumentException("child-to-parent model-unit ratio must be positive and finite");
        }
        return ratio;
    }

    /** Physical rail span in millimeters from its authored start/end frames. */
    public static float railLengthMm(SemanticInterface rail, float metresPerModelUnit) {
        Vector3f start = rail.require(RigRole.RAIL_START).referenceTransform().getTranslation(new Vector3f());
        Vector3f end = rail.require(RigRole.RAIL_END).referenceTransform().getTranslation(new Vector3f());
        return start.distance(end)
                * metresPerModelUnit * 1000;
    }

    /** Rail frame at a distance from {@code rail_start}; its orientation is inherited from that frame. */
    public static Matrix4f railFrame(SemanticInterface rail, float distanceMm, float metresPerModelUnit,
                                     Matrix4f out) {
        return railFrame(rail.require(RigRole.RAIL_START).referenceTransform(),
                rail.require(RigRole.RAIL_END).referenceTransform(), distanceMm, metresPerModelUnit, out);
    }

    /** Rail frame from the currently posed endpoint frames, used by renderers. */
    public static Matrix4f railFrame(Matrix4fc startFrame, Matrix4fc endFrame, float distanceMm,
                                     float metresPerModelUnit, Matrix4f out) {
        float dx = endFrame.m30() - startFrame.m30(), dy = endFrame.m31() - startFrame.m31();
        float dz = endFrame.m32() - startFrame.m32();
        float lengthMm = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) * metresPerModelUnit * 1000;
        float fraction = lengthMm <= 0 ? 0 : Math.clamp(distanceMm / lengthMm, 0, 1);
        return out.set(startFrame).setTranslation(startFrame.m30() + fraction * dx, startFrame.m31() + fraction * dy,
                startFrame.m32() + fraction * dz);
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
                Matrix4f fixed = socket(parent, slot.key());
                if (fixed == null) throw new IllegalStateException(gun.id() + ": missing mount_socket " + slot.key());
                socket.set(fixed);
            } else {
                SemanticInterface rail = parent.interfaceById(definition.rail());
                if (rail == null) throw new IllegalStateException(gun.id() + ": missing semantic rail " + definition.rail());
                railFrame(rail, fitted.notch() * GunDef.Rail.PITCH_MM, parentMetresPerUnit, socket);
            }
            out.mul(attach(socket, child.semanticRig().require(RigRole.MOUNT).referenceTransform(),
                    parentMetresPerUnit, child.metresPerUnit(parentMetresPerUnit), step, inverse));
            parent = child.semanticRig();
            parentMetresPerUnit = child.metresPerUnit(parentMetresPerUnit);
            definitions = child.slots();
            level = fitted.children();
        }
        return out.mul(child.semanticRig().require(RigRole.MUZZLE).referenceTransform());
    }

    /** Resolves one fixed parent socket by its stable slot key. */
    @Nullable
    public static Matrix4f socket(SemanticRig parent, String slotId) {
        SemanticInterface mountSocket = parent.interfaceById(slotId);
        return mountSocket == null || mountSocket.get(RigRole.MOUNT_SOCKET) == null ? null
                : mountSocket.require(RigRole.MOUNT_SOCKET).referenceTransform();
    }

    /** Fixed socket in its current model pose. */
    @Nullable
    public static Matrix4f socket(SemanticRig parent, String slotId, Matrix4f[] palette, Matrix4f out) {
        SemanticInterface mountSocket = parent.interfaceById(slotId);
        if (mountSocket == null || mountSocket.get(RigRole.MOUNT_SOCKET) == null) return null;
        int slot = mountSocket.require(RigRole.MOUNT_SOCKET).nodeSlot();
        return slot < 0 || slot >= palette.length ? null : out.set(palette[slot]);
    }
}
