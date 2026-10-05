package com.wf.mineassault.client.view;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArmSkinTest {
    private static ModelPart vanillaArm(float minX, float width) {
        ModelPart.Cube cube = new ModelPart.Cube(40, 16, minX, -2, -2, width, 12, 4,
                0, 0, 0, false, 64, 64, EnumSet.allOf(Direction.class));
        return new ModelPart(List.of(cube), Map.of());
    }

    private static ModelPart.Cube onlyCube(ModelPart part) {
        ModelPart.Cube[] result = new ModelPart.Cube[1];
        part.visit(new com.mojang.blaze3d.vertex.PoseStack(), (pose, path, index, cube) -> result[0] = cube);
        return result[0];
    }

    @Test
    void splitRetainsClassicAndSlimArmDimensionsAndUvStrips() {
        ArmSkin.Segments classic = ArmSkin.split(vanillaArm(-3, 4), false, false);
        ArmSkin.Segments slim = ArmSkin.split(vanillaArm(-2, 3), false, false);

        assertEquals(4, onlyCube(classic.upper()).maxX - onlyCube(classic.upper()).minX, 1e-6F);
        assertEquals(3, onlyCube(slim.upper()).maxX - onlyCube(slim.upper()).minX, 1e-6F);
        assertEquals(6 + ArmSkin.ELBOW_OVERLAP, onlyCube(classic.upper()).maxY - onlyCube(classic.upper()).minY,
                1e-6F);
        assertEquals(6, onlyCube(classic.lower()).maxY - onlyCube(classic.lower()).minY, 1e-6F);
        assertEquals(-1, classic.centerX(), 1e-6F);
        assertEquals(-0.5F, slim.centerX(), 1e-6F);
        assertEquals(2, onlyCube(classic.upper()).maxZ, 1e-6F);
        assertEquals(-2, onlyCube(classic.lower()).minZ, 1e-6F);
        assertEquals(40, classic.textureU());
        assertEquals(16, classic.upperTextureV());
        assertEquals(22, classic.lowerTextureV());
        ArmSkin.Segments left = ArmSkin.split(vanillaArm(-1, 3), true, false);
        ArmSkin.Segments rightSleeve = ArmSkin.split(vanillaArm(-2, 3), false, true);
        ArmSkin.Segments leftSleeve = ArmSkin.split(vanillaArm(-1, 3), true, true);
        assertEquals(32, left.textureU());
        assertEquals(48, left.upperTextureV());
        assertEquals(54, left.lowerTextureV());
        assertEquals(40, rightSleeve.textureU());
        assertEquals(32, rightSleeve.upperTextureV());
        assertEquals(38, rightSleeve.lowerTextureV());
        assertEquals(48, leftSleeve.textureU());
        assertEquals(48, leftSleeve.upperTextureV());
        assertEquals(54, leftSleeve.lowerTextureV());
    }

    @Test
    void solvedThirdPersonSegmentsReachTheGripWithoutStretchingEitherBone() {
        ModelPart arm = vanillaArm(-3, 4);
        arm.setPos(-5, 2, 0);
        ArmSkin.Segments segments = ArmSkin.split(arm, false, false);
        Matrix4f upper = new Matrix4f(), lower = new Matrix4f();
        Vector3f target = new Vector3f(-0.35F, 0.55F, -0.22F);

        ThirdPersonArmAdapter.solve(arm, segments, false, target, upper, lower);

        Vector3f shoulder = upper.getTranslation(new Vector3f());
        Vector3f elbow = lower.getTranslation(new Vector3f());
        Vector3f wrist = lower.transformPosition(0, 6 / 16F, 0, new Vector3f());
        assertEquals(6 / 16F, shoulder.distance(elbow), 1e-5F);
        assertEquals(6 / 16F, elbow.distance(wrist), 1e-5F);
        assertTrue(wrist.distance(target) < 1e-5F, "reachable target matches wrist without changing segment lengths");
    }
}
