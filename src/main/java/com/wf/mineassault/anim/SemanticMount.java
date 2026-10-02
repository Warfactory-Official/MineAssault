package com.wf.mineassault.anim;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;

import java.util.Map;

/** Seating relationship between independently authored models. Frames use the same model units. */
public final class SemanticMount {
    private SemanticMount() {
    }

    public static boolean canSeat(@Nullable SemanticRig gun, @Nullable SemanticRig magazine) {
        return gun != null && magazine != null && gun.has(RigRole.MAG_SOCKET) && magazine.has(RigRole.MOUNT);
    }

    /** Magazine model -> gun model: {@code gunSocket × inverse(magazineMount)}. */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, Matrix4f out) {
        return seat(gunSocket, magazineMount, out, new Matrix4f());
    }

    /** Allocation-free render path; {@code inverseScratch} must be distinct from {@code out}. */
    public static Matrix4f seat(Matrix4fc gunSocket, Matrix4fc magazineMount, Matrix4f out,
                                Matrix4f inverseScratch) {
        magazineMount.invertAffine(inverseScratch);
        return out.set(gunSocket).mul(inverseScratch);
    }

    /** Attachment model -> parent model: {@code parentSocket × inverse(attachment.MOUNT)}. */
    public static Matrix4f attach(Matrix4fc parentSocket, Matrix4fc attachmentMount, Matrix4f out,
                                  Matrix4f inverseScratch) {
        return seat(parentSocket, attachmentMount, out, inverseScratch);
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
        Vector3f start = startFrame.getTranslation(new Vector3f());
        Vector3f end = endFrame.getTranslation(new Vector3f());
        float lengthMm = start.distance(end) * metresPerModelUnit * 1000;
        float fraction = lengthMm <= 0 ? 0 : Math.clamp(distanceMm / lengthMm, 0, 1);
        start.lerp(end, fraction);
        return out.set(startFrame).setTranslation(start);
    }

    /** Resolves an attached barrel/suppressor exit into gun model space for sight zero and shot origins. */
    @Nullable
    public static Matrix4f effectiveMuzzle(GunDef gun, Map<Slot, Mount> tree, Matrix4f out) {
        if (gun.semanticRig() == null) return null;
        return effectiveMuzzle(gun.semanticRig(), gun.metresPerUnit(), gun.slots(), tree, new Matrix4f(), out);
    }

    @Nullable
    private static Matrix4f effectiveMuzzle(SemanticRig parent, float metresPerUnit,
                                            Map<Slot, GunDef.SlotDef> slotDefinitions,
                                            Map<Slot, Mount> children, Matrix4f parentToGun,
                                            Matrix4f out) {
        for (Slot slot : Slot.values()) {
            Mount fitted = children.get(slot);
            GunDef.SlotDef slotDefinition = slotDefinitions.get(slot);
            if (fitted == null || slotDefinition == null || fitted.def().semanticRig() == null) continue;
            Matrix4f socket;
            if (slotDefinition.rail() == null) {
                socket = socket(parent, slot.key());
            } else {
                SemanticInterface rail = parent.interfaceById(slotDefinition.rail());
                socket = rail == null ? null : railFrame(rail, fitted.notch() * GunDef.Rail.PITCH_MM,
                        metresPerUnit, new Matrix4f());
            }
            SemanticRig child = fitted.def().semanticRig();
            if (socket == null || !child.has(RigRole.MOUNT)) continue;
            Matrix4f childToGun = new Matrix4f(parentToGun).mul(socket)
                    .mul(child.require(RigRole.MOUNT).referenceTransform().invertAffine());
            if (child.has(RigRole.MUZZLE) && (slot == Slot.BARREL || fitted.def().suppressor())) {
                return out.set(childToGun).mul(child.require(RigRole.MUZZLE).referenceTransform());
            }
            Matrix4f nested = effectiveMuzzle(child, fitted.def().metresPerUnit(), fitted.def().slots(),
                    fitted.children(), childToGun, out);
            if (nested != null) return nested;
        }
        return null;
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
