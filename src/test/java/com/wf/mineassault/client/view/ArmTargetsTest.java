package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ArmTargetsTest {
    @Test
    void anAuthoredHandTargetOverridesTheGunGripWithoutMovingTheGun() {
        Matrix4f[] current = {new Matrix4f().translation(1, 2, 3), new Matrix4f()};
        Matrix4f[] reference = {new Matrix4f().translation(1, 2, 3), new Matrix4f()};
        Matrix4f[] motion = {new Matrix4f(), new Matrix4f().translation(-4, 5, 6)};

        Vector3f explicit = resolve(true, 1, 0, motion, reference, new Matrix4f(), false);
        Vector3f defaultGrip = resolve(false, 1, 0, current, reference, new Matrix4f(), false);

        assertEquals(-3, explicit.x, 1e-6F);
        assertEquals(7, explicit.y, 1e-6F);
        assertEquals(9, explicit.z, 1e-6F);
        assertEquals(1, defaultGrip.x, 1e-6F);
        assertEquals(2, defaultGrip.y, 1e-6F);
        assertEquals(3, defaultGrip.z, 1e-6F);
        assertEquals(1, current[0].m30(), 0, "resolving a hand goal never changes the gun pose");
    }

    @Test
    void missingSupportGripUsesViewmodelRest() {
        Vector3f rest = resolve(false, -1, -1, new Matrix4f[0], new Matrix4f[0], new Matrix4f(), true);

        assertEquals(ArmTargets.LEFT_REST.x(), rest.x, 1e-6F);
        assertEquals(ArmTargets.LEFT_REST.y(), rest.y, 1e-6F);
        assertEquals(ArmTargets.LEFT_REST.z(), rest.z, 1e-6F);
    }

    @Test
    void explicitViewmodelTargetUsesWeaponPoseButNotGunRootAnimation() {
        Matrix4f modelToView = new Matrix4f().translation(0.3F, -0.2F, -0.1F).rotateY(0.6F);
        Matrix4f viewToModel = new Matrix4f(modelToView).invertAffine();
        Matrix4f[] current = {new Matrix4f().translation(100, 50, 20)};
        Matrix4f[] reference = {new Matrix4f().translation(1, 2, 3)};
        Matrix4f[] motion = {new Matrix4f().translation(-0.3F, -0.4F, 0.2F)};
        Vector3f expectedView = new Matrix4f(motion[0]).mul(new Matrix4f(modelToView).mul(reference[0]))
                .getTranslation(new Vector3f());

        Vector3f handModel = ArmTargets.resolve(true, 0, 0, motion, reference, modelToView, viewToModel,
                true, new Vector3f(), new Matrix4f(), new Matrix4f());
        Vector3f handView = modelToView.transformPosition(handModel, new Vector3f());

        assertEquals(expectedView.x, handView.x, 1e-5F);
        assertEquals(expectedView.y, handView.y, 1e-5F);
        assertEquals(expectedView.z, handView.z, 1e-5F);
        assertEquals(100, current[0].m30(), 0, "resolving a hand goal never changes the gun pose");
    }

    private static Vector3f resolve(boolean override, int animatedTarget, int grip, Matrix4f[] current,
                                    Matrix4f[] reference, Matrix4f modelToView, boolean left) {
        return ArmTargets.resolve(override, animatedTarget, grip, current, reference, modelToView,
                new Matrix4f(modelToView).invertAffine(), left, new Vector3f(), new Matrix4f(), new Matrix4f());
    }
}
