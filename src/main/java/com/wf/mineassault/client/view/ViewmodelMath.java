package com.wf.mineassault.client.view;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Transform;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3fc;

/**
 * Model units -> view space (eye at origin, -Z forward), Modular Warfare enhanced order
 * ({@code RenderGunEnhanced}): {@code Ry90 S(K) Ry90 T(base) S(base) Ry-90 R(base; Y,X,Z)}, then
 * {@code R(hip + sprint*s*(1-a) + aim*a; X,Y,Z) T(same sum)}, then sight {@code T(aimOffset*a) R(aimRotate*a; Y,X,Z)}.
 * hip/aim/sprint additive (MW), not poses to interpolate between.
 */
public final class ViewmodelMath {
    /** MW {@code 1/sizeFactor} under a 1e-5 near plane == this under vanilla's 0.05: same clipping. */
    public static final float K = 0.5F;
    private static final float HALF_PI = (float) (Math.PI / 2);

    private ViewmodelMath() {
    }

    public static Matrix4f viewmodel(GunDef.Viewmodel vm, float ads, float sprint, @Nullable Vector3fc aimOffset,
                                     @Nullable Vector3fc aimRotate, Matrix4f out) {
        Transform base = vm.base();
        out.rotationY(HALF_PI).scale(K).rotateY(HALF_PI)
                .translate(base.translate().x(), base.translate().y(), base.translate().z())
                .scale(base.scale().x(), base.scale().y(), base.scale().z())
                .rotateY(-HALF_PI)
                .rotateY(rad(base.rotate().y())).rotateX(rad(base.rotate().x())).rotateZ(rad(base.rotate().z()));
        float s = sprint * (1 - ads);
        Transform h = vm.hip();
        Transform a = vm.aim();
        Transform p = vm.sprint();
        out.rotateX(rad(h.rotate().x() + p.rotate().x() * s + a.rotate().x() * ads))
                .rotateY(rad(h.rotate().y() + p.rotate().y() * s + a.rotate().y() * ads))
                .rotateZ(rad(h.rotate().z() + p.rotate().z() * s + a.rotate().z() * ads))
                .translate(h.translate().x() + p.translate().x() * s + a.translate().x() * ads,
                        h.translate().y() + p.translate().y() * s + a.translate().y() * ads,
                        h.translate().z() + p.translate().z() * s + a.translate().z() * ads);
        if (aimOffset != null) {
            out.translate(aimOffset.x() * ads, aimOffset.y() * ads, aimOffset.z() * ads);
        }
        if (aimRotate != null) {
            out.rotateY(rad(aimRotate.y() * ads)).rotateX(rad(aimRotate.x() * ads)).rotateZ(rad(aimRotate.z() * ads));
        }
        return out;
    }

    /** World-projection angle -> hand-projection angle with the same screen position: {@code tan h = tan w * f_w / f_h}. */
    public static float handAngle(float deg, float worldFovDeg, float handFovDeg) {
        return (float) Math.toDegrees(Math.atan(Math.tan(Math.toRadians(deg))
                * Math.tan(Math.toRadians(handFovDeg) / 2) / Math.tan(Math.toRadians(worldFovDeg) / 2)));
    }

    public static float rad(float deg) {
        return deg * ((float) Math.PI / 180F);
    }

    /** Smoothstep. */
    public static float ease(float x) {
        return x * x * (3 - 2 * x);
    }
}
