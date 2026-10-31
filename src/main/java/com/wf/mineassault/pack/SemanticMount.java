package com.wf.mineassault.pack;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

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
