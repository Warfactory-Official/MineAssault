package com.wf.mineassault.client;

import com.wf.mineassault.client.view.ScopeMath;
import com.wf.mineassault.pack.def.AttachmentDef;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ScopeMathTest {
    private static final Vector3f X = new Vector3f(1, 0, 0);
    private static final Vector3f Y = new Vector3f(0, 1, 0);
    private static final Vector3f AXIS = new Vector3f(0, 0, -1);

    private static double tanHalf(float fovDeg) {
        return Math.tan(Math.toRadians(fovDeg) / 2);
    }

    private static AttachmentDef.Sight sight(boolean pip, String lensNode) {
        return new AttachmentDef.Sight(List.of(4.5F, 10F), pip, null, lensNode, null, null, 0, List.of(100F),
                null);
    }

    @Test
    void scopePictureMagnifiesTheLensAngleByZoom() {
        float lensTan = 0.2F;
        assertEquals(lensTan, tanHalf(ScopeMath.fovDeg(lensTan, 70, 70, 1)), 1e-6, "1x = what the lens covers");
        assertEquals(lensTan / 4.5, tanHalf(ScopeMath.fovDeg(lensTan, 70, 70, 4.5F)), 1e-6);
        // Hand projection narrower than the world's: the lens covers more world than its hand angle.
        double world = lensTan * Math.tan(Math.toRadians(70) / 2) / Math.tan(Math.toRadians(55) / 2);
        assertEquals(world / 10, tanHalf(ScopeMath.fovDeg(lensTan, 55, 70, 10)), 1e-6);
    }

    @Test
    void pipSightKeepsTheGunZoomForTheWorld() {
        assertEquals(1.5F, ScopeMath.worldZoom(1.5F, sight(true, "ocular")), "PiP: magnification in the picture");
        assertEquals(4.5F, ScopeMath.worldZoom(1.5F, sight(true, null)), "pip without lens = zoomed sight");
        assertEquals(4.5F, ScopeMath.worldZoom(1.5F, sight(false, "ocular")));
    }

    @Test
    void turnSlowsByMagnificationOnlyWhileThePictureIsShown() {
        assertEquals(1.5F, ScopeMath.turnZoom(1.5F, 10, 1, false), "third person / no lens: world zoom");
        assertEquals(10F, ScopeMath.turnZoom(1.5F, 10, 1, true), 1e-6);
        assertEquals(5.5F, ScopeMath.turnZoom(1.5F, 10, 0.5F, true), 1e-6);
        assertEquals(1.5F, ScopeMath.turnZoom(1.5F, 10, 0, true), 1e-6);
    }

    @Test
    void shadowOpensAtThePupilAndClosesAway() {
        float[] out = new float[3];
        float r = 0.02F;
        ScopeMath.shadow(new Vector3f(), AXIS, X, Y, r, 0.1F, out);
        assertEquals(0, out[0], 1e-6);
        assertEquals(0, out[1], 1e-6);
        assertEquals(0.94F, out[2], 1e-6, "full picture, thin tube ring");
        // Pupil 0.02 in front of the eye: eye 20% too far back.
        ScopeMath.shadow(new Vector3f(0, 0, -0.02F), AXIS, X, Y, r, 0.1F, out);
        assertEquals(0.94F * (1 - 1.5F * 0.2F), out[2], 1e-5);
        ScopeMath.shadow(new Vector3f(0, 0, -0.1F), AXIS, X, Y, r, 0.1F, out);
        assertEquals(0, out[2], 1e-6, "twice the relief: black");
    }

    @Test
    void lateralEyeOffsetMovesTheHoleAway() {
        float[] out = new float[3];
        float r = 0.02F;
        // Pupil 0.35 r to the right of the eye => eye 0.35 r left of the axis => hole at the right rim.
        ScopeMath.shadow(new Vector3f(0.35F * r, 0, 0), AXIS, X, Y, r, 0.1F, out);
        assertEquals(1, out[0], 1e-5);
        assertEquals(0, out[1], 1e-6);
        // Picture axes rolled 90 deg: the same offset lands on picture y.
        ScopeMath.shadow(new Vector3f(0.35F * r, 0, 0), AXIS, Y, new Vector3f(-1, 0, 0), r, 0.1F, out);
        assertEquals(0, out[0], 1e-5);
        assertEquals(-1, out[1], 1e-5);
        // Axis tilted up, pupil on the eye: aligned; offset along the axis only changes relief.
        float a = 0.05F;
        Vector3f tilted = new Vector3f(0, (float) Math.sin(a), -(float) Math.cos(a));
        ScopeMath.shadow(new Vector3f(), tilted, X, new Vector3f(0, (float) Math.cos(a), (float) Math.sin(a)), r, 0.1F,
                out);
        assertEquals(0, out[1], 1e-6);
        ScopeMath.shadow(new Vector3f(tilted).mul(0.01F), tilted, X,
                new Vector3f(0, (float) Math.cos(a), (float) Math.sin(a)), r, 0.1F, out);
        assertEquals(0, out[1], 1e-5);
        assertEquals(0.94F * (1 - 1.5F * 0.1F), out[2], 1e-5);
    }

    @Test
    void zoomLevelsWrap() {
        assertEquals(1, ScopeMath.step(0, 2, 1));
        assertEquals(0, ScopeMath.step(1, 2, 1));
        assertEquals(1, ScopeMath.step(0, 2, -1));
        assertEquals(0, ScopeMath.step(0, 1, 1));
    }

    /**
     * PiP culling at the narrowest picture: vanilla's camera-cell fit ends (no bound in it: a narrower FOV spins the
     * render thread for good). Picture = square target, far = render distance x 4.
     */
    @Test
    void narrowestPictureStillCulls() {
        for (float far : new float[]{128, 768, 2048}) {
            float fov = ScopeMath.minFovDeg(far);
            for (float yaw = 0; yaw < 360; yaw += 37) {
                Matrix4f view = new Matrix4f().rotateX((float) Math.toRadians(13)).rotateY((float) Math.toRadians(yaw));
                Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(fov), 1, 0.05F, far);
                Frustum f = new Frustum(view, proj);
                f.prepare(3.3, -58.4, 7.9);
                assertTimeoutPreemptively(Duration.ofSeconds(1), () -> f.offsetToFullyIncludeCameraCube(8),
                        "far " + far + " fov " + fov + " yaw " + yaw);
            }
        }
    }
}
