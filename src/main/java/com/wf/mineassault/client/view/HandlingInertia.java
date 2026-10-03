package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.MassProperties;
import org.joml.Matrix3f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Assembles component tensors at a gun-local handling pivot using the parallel-axis theorem. */
public final class HandlingInertia {
    private final Matrix3f local = new Matrix3f();
    private final Matrix3f covariance = new Matrix3f();
    private final Matrix3f linear = new Matrix3f();
    private final Matrix3f transposed = new Matrix3f();
    private final Matrix3f transformed = new Matrix3f();
    private final Matrix3f placed = new Matrix3f();
    private final Vector3f center = new Vector3f();
    private final Vector3f radius = new Vector3f();
    private final Matrix3f tensor = new Matrix3f();
    private float mass;

    public void clear() {
        tensor.zero();
        mass = 0;
    }

    /**
     * Adds one component. {@code componentToAssembly} maps component model units to gun model units; canonical
     * component center and inertia remain in SI units. Its linear part also carries any authored fit scale.
     */
    public void add(MassProperties properties, Matrix4fc componentToAssembly, float componentMetresPerUnit,
                    float assemblyMetresPerUnit, Vector3fc pivotMeters) {
        if (!(componentMetresPerUnit > 0) || !(assemblyMetresPerUnit > 0)) return;
        float ratio = assemblyMetresPerUnit / componentMetresPerUnit;
        linear.set(componentToAssembly).scale(ratio);
        properties.tensor(local);

        // Inertia I = tr(C)E - C for the second-moment matrix C = integral(r r^T dm).
        float halfTrace = 0.5F * (local.m00() + local.m11() + local.m22());
        covariance.set(halfTrace - local.m00(), -local.m01(), -local.m02(),
                -local.m10(), halfTrace - local.m11(), -local.m12(),
                -local.m20(), -local.m21(), halfTrace - local.m22());
        linear.transpose(transposed);
        linear.mul(covariance, transformed).mul(transposed, transformed);
        float trace = transformed.m00() + transformed.m11() + transformed.m22();
        placed.set(trace - transformed.m00(), -transformed.m01(), -transformed.m02(),
                -transformed.m10(), trace - transformed.m11(), -transformed.m12(),
                -transformed.m20(), -transformed.m21(), trace - transformed.m22());

        properties.centerOfMass(center).div(componentMetresPerUnit);
        componentToAssembly.transformPosition(center);
        center.mul(assemblyMetresPerUnit);
        radius.set(center).sub(pivotMeters);
        float r2 = radius.lengthSquared();
        float m = properties.massKg();
        placed.m00(placed.m00() + m * (r2 - radius.x * radius.x));
        placed.m11(placed.m11() + m * (r2 - radius.y * radius.y));
        placed.m22(placed.m22() + m * (r2 - radius.z * radius.z));
        placed.m01(placed.m01() - m * radius.x * radius.y);
        placed.m10(placed.m10() - m * radius.x * radius.y);
        placed.m02(placed.m02() - m * radius.x * radius.z);
        placed.m20(placed.m20() - m * radius.x * radius.z);
        placed.m12(placed.m12() - m * radius.y * radius.z);
        placed.m21(placed.m21() - m * radius.y * radius.z);
        tensor.add(placed);
        mass += m;
    }

    public float massKg() {
        return mass;
    }

    public Matrix3f tensor(Matrix3f out) {
        return out.set(tensor);
    }

    /** Server-authorized tuning multiplier; canonical component masses and tensors remain unchanged. */
    public void scale(float multiplier) {
        if (Float.isFinite(multiplier) && multiplier >= 0) tensor.scale(multiplier);
    }

    /** Pitch rotates around assembly X; yaw rotates around assembly Y. */
    public float pitchKgM2() {
        return tensor.m00();
    }

    public float yawKgM2() {
        return tensor.m11();
    }

    /** Box default for legacy models, with an authored meshless {@code mass_center} frame taking precedence. */
    public static MassProperties fromBounds(float massKg, float minX, float minY, float minZ, float maxX,
                                            float maxY, float maxZ, float metresPerUnit,
                                            Vector3fc authoredCenterModelUnits) {
        Vector3f center = authoredCenterModelUnits == null
                ? new Vector3f((minX + maxX) * 0.5F, (minY + maxY) * 0.5F, (minZ + maxZ) * 0.5F)
                : new Vector3f(authoredCenterModelUnits);
        center.mul(metresPerUnit);
        return MassProperties.box(massKg, center, (maxX - minX) * metresPerUnit,
                (maxY - minY) * metresPerUnit, (maxZ - minZ) * metresPerUnit);
    }
}
