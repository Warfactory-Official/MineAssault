package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Matrix4fc;

/** Places one uniformly half-scale player arm from its wrist back toward the offscreen shoulder. */
final class ArmViewPose {
    static final float ARM_SCALE = 0.5F;
    static final float ARM_LENGTH_METRES = (12F / 16F) * ARM_SCALE;
    static final float ARM_BONE_METRES = ARM_LENGTH_METRES / 2F;
    static final float WRIST_END_METRES = (10F / 16F) * ARM_SCALE;
    private static final float BODY_X_METRES = 0.17F;
    private static final float BODY_Y_METRES = -0.40F;
    private static final float BODY_Z_METRES = 0.10F;
    private static final float DEBUG_BODY_DEPTH_METRES = 0.35F;
    private static final float DEBUG_BODY_BOTTOM_NDC = -0.96F;
    private static final float BODY_SIDE_NDC = 0.25F;
    private static final Vector3f ARM_AXIS = new Vector3f(0, 1, 0);

    private ArmViewPose() { }

    /** Uniformly scales around the gun-anchored wrist; vanilla +Y points from body toward wrist. */
    static Matrix4f fromWristBackToShoulder(Vector3fc wrist, Vector3fc body, Matrix4f out,
                                            Vector3f direction, Quaternionf rotation) {
        direction.set(wrist).sub(body);
        if (direction.lengthSquared() < 1e-10F) direction.set(0, 1, 0);
        direction.normalize();
        rotation.rotationTo(ARM_AXIS, direction);
        Vector3f origin = new Vector3f(wrist).fma(-WRIST_END_METRES, direction);
        return out.identity().translation(origin).rotate(rotation).scale(ARM_SCALE);
    }

    /** Body/shoulder rest point below the screen and just behind the camera near plane. */
    static Vector3f bodyAnchor(boolean left, Vector3f out) {
        return out.set(left ? -BODY_X_METRES : BODY_X_METRES, BODY_Y_METRES, BODY_Z_METRES);
    }

    /** Visible edge proxy for the debug skeleton when the actual body anchor is just below the viewport. */
    static Vector3f debugBodyAnchor(boolean left, float verticalFovDegrees, float aspect, Vector3f out) {
        float halfHeight = DEBUG_BODY_DEPTH_METRES * (float) Math.tan(Math.toRadians(verticalFovDegrees) * 0.5);
        float halfWidth = halfHeight * aspect;
        return out.set((left ? -1 : 1) * BODY_SIDE_NDC * halfWidth,
                DEBUG_BODY_BOTTOM_NDC * halfHeight, -DEBUG_BODY_DEPTH_METRES);
    }

    /** The arm's shoulder end extends from the wrist toward the body anchor. */
    static Vector3f bodyEnd(Vector3fc wrist, Vector3fc body, Vector3f out, Vector3f direction) {
        direction.set(body).sub(wrist);
        if (direction.lengthSquared() < 1e-10F) return out.set(wrist);
        direction.normalize();
        return out.set(wrist).fma(ARM_LENGTH_METRES, direction);
    }

    static boolean armEndVisible(Matrix4fc projection, Vector3fc wrist, Vector3fc body,
                                 Vector3f end, Vector3f direction, Vector4f clip) {
        bodyEnd(wrist, body, end, direction);
        projection.transform(clip.set(end, 1));
        if (!(clip.w > 1e-5F)) return false;
        float x = clip.x / clip.w, y = clip.y / clip.w, z = clip.z / clip.w;
        return Math.abs(x) <= 1 && Math.abs(y) <= 1 && z >= -1 && z <= 1;
    }

    /** Elbow for a debug two-line skeleton; the rendered arm remains one uniformly half-scale mesh. */
    static Vector3f debugElbow(Vector3fc shoulder, Vector3fc palm, Vector3fc pole, Vector3f out,
                               Vector3f direction, Vector3f perpendicular) {
        direction.set(palm).sub(shoulder);
        float distance = direction.length();
        if (distance < 1e-6F) return out.set(shoulder);
        direction.div(distance);
        float upper = ARM_BONE_METRES, lower = ARM_BONE_METRES;
        float reach = Math.clamp(distance, 1e-4F, (upper + lower) * 0.97F);
        float along = (upper * upper - lower * lower + reach * reach) / (2 * reach);
        float bend = (float) Math.sqrt(Math.max(upper * upper - along * along, 0));
        perpendicular.set(pole).fma(-pole.dot(direction), direction);
        if (perpendicular.lengthSquared() < 1e-10F) perpendicular.set(direction.y, -direction.x, 0);
        perpendicular.normalize();
        return out.set(shoulder).fma(along, direction).fma(bend, perpendicular);
    }
}
