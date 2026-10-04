package com.wf.mineassault.client.anim;

import com.wf.gemrender.gltf.NodeTable;
import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MotionBindingTest {
    @Test
    void retargetTrackInterpolatesMetricPositionsAndRotationAtTargetOffsets() {
        float[][] keys = {
                {1, 2, 3, 0, 0, 0, 1, 1, 1, 1},
                {3, 4, 5, 0, 0, 1, 0, 1, 1, 1}
        };
        MotionBinding.Track track = new MotionBinding.Track(new float[]{0, 2}, keys, 3 * NodeTable.TRS_STRIDE);
        float[] pose = new float[6 * NodeTable.TRS_STRIDE];

        track.apply(1, pose);

        int base = 3 * NodeTable.TRS_STRIDE;
        assertEquals(2, pose[base], 1e-6F);
        assertEquals(3, pose[base + 1], 1e-6F);
        assertEquals(4, pose[base + 2], 1e-6F);
        assertEquals(0, pose[base + NodeTable.ROTATION], 1e-6F);
        assertEquals(0, pose[base + NodeTable.ROTATION + 1], 1e-6F);
        assertEquals(0.7071068F, pose[base + NodeTable.ROTATION + 2], 1e-5F);
        assertEquals(0.7071068F, pose[base + NodeTable.ROTATION + 3], 1e-5F);
        assertEquals(1, pose[base + NodeTable.SCALE], 1e-6F);
    }

    @Test
    void retargetTrackClampsOutsideItsAuthoredWindow() {
        float[][] keys = {{1, 0, 0, 0, 0, 0, 1, 1, 1, 1}, {5, 0, 0, 0, 0, 0, 1, 1, 1, 1}};
        MotionBinding.Track track = new MotionBinding.Track(new float[]{0, 1}, keys, 0);
        float[] pose = new float[NodeTable.TRS_STRIDE];

        track.apply(-1, pose);
        assertEquals(1, pose[0]);
        track.apply(3, pose);
        assertEquals(5, pose[0]);
    }

    @Test
    void sameModelSpaceMotionBindsToDifferentTargetModelFrames() {
        Matrix4f motionDelta = new Matrix4f().translation(0.1F, 0, 0);
        Matrix4f firstTarget = new Matrix4f().translation(1, 2, 3);
        Matrix4f secondTarget = new Matrix4f().translation(-4, 0.5F, 8);

        Matrix4f identityParent = new Matrix4f();
        Vector3f first = MotionBinding.retargetModelDelta(firstTarget, identityParent, motionDelta, 10,
                        new Matrix4f(), new Matrix4f())
                .getTranslation(new Vector3f());
        Vector3f second = MotionBinding.retargetModelDelta(secondTarget, identityParent, motionDelta, 10,
                        new Matrix4f(), new Matrix4f())
                .getTranslation(new Vector3f());

        assertEquals(2, first.x, 1e-6F);
        assertEquals(-3, second.x, 1e-6F);
        assertEquals(1, first.x - 1, 1e-6F);
        assertEquals(1, second.x + 4, 1e-6F);
    }

    @Test
    void modelSpaceMotionIsConvertedThroughNestedTargetParent() {
        Matrix4f parent = new Matrix4f().translation(0.2F, 0.3F, 0.4F).rotateZ((float) Math.PI / 2);
        Matrix4f hand = new Matrix4f(parent).translate(0.1F, 0.2F, 0.3F);
        Matrix4f delta = new Matrix4f().translation(0.25F, 0, 0);

        Matrix4f local = MotionBinding.retargetModelDelta(hand, parent, delta, 4, new Matrix4f(),
                new Matrix4f());
        Matrix4f actualWorld = new Matrix4f(parent).mul(local);
        Matrix4f expectedWorld = new Matrix4f().translation(1, 0, 0).mul(hand);

        assertEquals(expectedWorld.m30(), actualWorld.m30(), 1e-5F);
        assertEquals(expectedWorld.m31(), actualWorld.m31(), 1e-5F);
        assertEquals(expectedWorld.m32(), actualWorld.m32(), 1e-5F);
    }
}
