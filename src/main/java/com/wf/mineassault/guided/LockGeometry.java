package com.wf.mineassault.guided;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Lock gate: {@code |point - eye| <= range && angle(dir, point - eye) <= cone}; {@code dir} unit. */
public final class LockGeometry {
    private LockGeometry() {
    }

    public static double offAxisDeg(Vec3 eye, Vec3 dir, Vec3 point) {
        Vec3 to = point.subtract(eye);
        double len = to.length();
        if (len < 1e-6) {
            return 0;
        }
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dir.dot(to) / len))));
    }

    public static boolean inGate(Vec3 eye, Vec3 dir, Vec3 point, double coneDeg, double range) {
        return point.distanceToSqr(eye) <= range * range && offAxisDeg(eye, dir, point) <= coneDeg;
    }

    /** Box around the cone {@code eye -> eye + dir * range}, half-angle {@code coneDeg <= 90}. */
    public static AABB coneBox(Vec3 eye, Vec3 dir, double coneDeg, double range) {
        double r = range * Math.sin(Math.toRadians(coneDeg));
        Vec3 end = eye.add(dir.scale(range));
        return new AABB(eye, end).inflate(r);
    }
}
