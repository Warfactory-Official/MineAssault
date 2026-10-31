package com.wf.mineassault.pack;

import org.joml.AxisAngle4f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Partial rigid motion {@code identity -> full}: screw about the motion's own axis, scale lerped. */
public final class Hinge {
    private Hinge() {
    }

    /** {@code t} in [0, 1]: 0 => identity, 1 => {@code full} exactly; pivot rotation => circular arc. */
    public static Matrix4f partial(Matrix4fc full, float t, Matrix4f out) {
        if (t >= 1) {
            return out.set(full);
        }
        if (t <= 0) {
            return out.identity();
        }
        Vector3f scale = full.getScale(new Vector3f());
        AxisAngle4f rotation = new AxisAngle4f(full.getUnnormalizedRotation(new Quaternionf()).normalize());
        Vector3f move = full.getTranslation(new Vector3f());
        Vector3f axis = new Vector3f(rotation.x, rotation.y, rotation.z);
        float sx = 1 + (scale.x - 1) * t, sy = 1 + (scale.y - 1) * t, sz = 1 + (scale.z - 1) * t;
        if (rotation.angle < 1e-6F || axis.lengthSquared() < 1e-12F) {
            return out.translation(move.mul(t)).scale(sx, sy, sz);
        }
        axis.normalize();
        Vector3f along = new Vector3f(axis).mul(move.dot(axis));
        Vector3f across = move.sub(along);
        // (I - R) p = across, p . axis = 0
        Vector3f pivot = new Vector3f(axis).cross(across).mul(1 / (float) Math.tan(rotation.angle / 2)).add(across)
                .mul(0.5F);
        return out.translation(along.mul(t).add(pivot)).rotate(rotation.angle * t, axis)
                .translate(-pivot.x, -pivot.y, -pivot.z).scale(sx, sy, sz);
    }
}
