package com.wf.mineassault.client.view;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MountRenderTest {
    @Test
    void replacingLensLeavesScopeHousingAndRestPaletteUntouched() {
        Matrix4f[] rest = {
                new Matrix4f().translation(1, 0, 0),
                new Matrix4f().translation(0, 2, 0),
                new Matrix4f().translation(0, 0, 3)
        };

        Matrix4f[] reticleWindow = MountRender.withoutLens(rest, 1);

        assertFalse(reticleWindow[0].equals(new Matrix4f().zero()), "housing before lens remains drawn");
        assertTrue(reticleWindow[1].equals(new Matrix4f().zero()), "only lens surface is suppressed");
        assertFalse(reticleWindow[2].equals(new Matrix4f().zero()), "housing after lens remains drawn");
        assertTrue(rest[1].equals(new Matrix4f().translation(0, 2, 0)), "rest palette is not mutated");
        assertTrue(reticleWindow != rest, "render palette is a separate array");
    }
}
