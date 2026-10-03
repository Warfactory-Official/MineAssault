package com.wf.mineassault.pack.def;

import org.joml.Matrix3f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Physical properties of one independently mounted component; distances are metres, inertia is kg m^2. */
public record MassProperties(float massKg, Vector3f centerOfMass, Vector3f principalInertia) {
    public MassProperties {
        if (!Float.isFinite(massKg) || massKg < 0) {
            throw new IllegalArgumentException("massKg must be finite and non-negative");
        }
        if (centerOfMass == null || principalInertia == null || !finite(centerOfMass)
                || !finite(principalInertia)) {
            throw new IllegalArgumentException("center of mass and principal inertia must be finite vectors");
        }
        centerOfMass = new Vector3f(centerOfMass);
        principalInertia = new Vector3f(principalInertia);
        if (principalInertia.x < 0 || principalInertia.y < 0 || principalInertia.z < 0) {
            throw new IllegalArgumentException("principal inertia must be non-negative");
        }
        float tolerance = Math.max(1e-6F, principalInertia.length() * 1e-5F);
        if (principalInertia.x + principalInertia.y + tolerance < principalInertia.z
                || principalInertia.x + principalInertia.z + tolerance < principalInertia.y
                || principalInertia.y + principalInertia.z + tolerance < principalInertia.x) {
            throw new IllegalArgumentException("principal inertia violates rigid-body triangle inequalities");
        }
        if (massKg == 0 && principalInertia.lengthSquared() > tolerance * tolerance) {
            throw new IllegalArgumentException("zero-mass component cannot have non-zero inertia");
        }
    }

    @Override
    public Vector3f centerOfMass() {
        return new Vector3f(centerOfMass);
    }

    @Override
    public Vector3f principalInertia() {
        return new Vector3f(principalInertia);
    }

    public Vector3f centerOfMass(Vector3f out) {
        return out.set(centerOfMass);
    }

    /** The local principal axes coincide with the authored component X/Y/Z axes. */
    public Matrix3f tensor(Matrix3f out) {
        return out.zero().m00(principalInertia.x).m11(principalInertia.y).m22(principalInertia.z);
    }

    /** Uniform-box estimate used by importers when no more specific mass data is authored. */
    public static MassProperties box(float massKg, Vector3fc centerOfMass, float widthM, float heightM,
                                     float lengthM) {
        if (!(widthM >= 0) || !(heightM >= 0) || !(lengthM >= 0)
                || !Float.isFinite(widthM + heightM + lengthM)) {
            throw new IllegalArgumentException("box dimensions must be finite and non-negative");
        }
        float scale = massKg / 12F;
        return new MassProperties(massKg, new Vector3f(centerOfMass),
                new Vector3f(scale * (heightM * heightM + lengthM * lengthM),
                        scale * (widthM * widthM + lengthM * lengthM),
                        scale * (widthM * widthM + heightM * heightM)));
    }

    private static boolean finite(Vector3fc vector) {
        return Float.isFinite(vector.x()) && Float.isFinite(vector.y()) && Float.isFinite(vector.z());
    }
}
