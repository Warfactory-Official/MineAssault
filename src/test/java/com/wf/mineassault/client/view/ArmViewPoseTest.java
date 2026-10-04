package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArmViewPoseTest {
    @Test
    void armIsUniformlyHalfScaleAndItsWristEndMatchesTheGunGrip() {
        Vector3f wrist = new Vector3f(0.2F, -0.3F, -0.2F);
        Vector3f body = new Vector3f(0.17F, -0.40F, 0.1F);
        Matrix4f pose = ArmViewPose.fromWristBackToShoulder(wrist, body, new Matrix4f(),
                new Vector3f(), new Quaternionf());
        Vector3f transformedWrist = pose.transformPosition(new Vector3f(0, 10F / 16F, 0));
        Vector3f bodyEnd = pose.transformPosition(new Vector3f(0, -2F / 16F, 0));

        assertEquals(wrist.x, transformedWrist.x, 1e-6F);
        assertEquals(wrist.y, transformedWrist.y, 1e-6F);
        assertEquals(wrist.z, transformedWrist.z, 1e-6F);
        assertTrue(new Vector3f(body).sub(wrist).dot(new Vector3f(bodyEnd).sub(wrist)) > 0,
                "the arm's non-wrist end points back toward the body anchor");
        assertEquals(ArmViewPose.ARM_SCALE, pose.transformDirection(new Vector3f(1, 0, 0)).length(), 1e-6F);
        assertEquals(ArmViewPose.ARM_SCALE, pose.transformDirection(new Vector3f(0, 1, 0)).length(), 1e-6F);
        assertEquals(ArmViewPose.ARM_SCALE, pose.transformDirection(new Vector3f(0, 0, 1)).length(), 1e-6F);
        assertEquals(ArmViewPose.ARM_LENGTH_METRES,
                new Vector3f(bodyEnd).distance(wrist), 1e-5F);
    }

    @Test
    void bodyAnchorIsAtTheBottomOfTheViewAndArmRunsFromGripTowardIt() {
        float fov = 70, aspect = 16F / 9F;
        Vector3f body = ArmViewPose.debugBodyAnchor(false, fov, aspect, new Vector3f());
        Vector3f offscreenBody = ArmViewPose.bodyAnchor(false, new Vector3f());
        float verticalNdc = body.y / (-body.z * (float) Math.tan(Math.toRadians(fov) * 0.5));
        Vector3f wrist = new Vector3f(0.2F, -0.2F, -0.3F);
        Vector3f end = ArmViewPose.bodyEnd(wrist, body, new Vector3f(), new Vector3f());

        assertEquals(-0.96F, verticalNdc, 1e-5F);
        assertTrue(offscreenBody.z > 0, "the shoulder/body endpoint starts behind the near plane");
        assertEquals(ArmViewPose.ARM_LENGTH_METRES, end.distance(wrist), 1e-6F);
        assertTrue(new Vector3f(body).sub(wrist)
                .dot(new Vector3f(end).sub(wrist)) > 0, "the arm runs from wrist toward its body anchor");
    }
}
