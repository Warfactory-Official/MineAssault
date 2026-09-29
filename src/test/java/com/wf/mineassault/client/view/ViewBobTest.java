package com.wf.mineassault.client.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewBobTest {
    /** Body of vanilla 1.21.1 {@code GameRenderer.bobView}. */
    static Matrix4f vanilla(float walk, float f2) {
        PoseStack ps = new PoseStack();
        float f1 = -walk;
        ps.translate(Mth.sin(f1 * (float) Math.PI) * f2 * 0.5F, -Math.abs(Mth.cos(f1 * (float) Math.PI) * f2), 0.0F);
        ps.mulPose(Axis.ZP.rotationDegrees(Mth.sin(f1 * (float) Math.PI) * f2 * 3.0F));
        ps.mulPose(Axis.XP.rotationDegrees(Math.abs(Mth.cos(f1 * (float) Math.PI - 0.2F) * f2) * 5.0F));
        return new Matrix4f(ps.last().pose());
    }

    @Test
    void amplitudeGates() {
        assertEquals(0, ViewBob.amplitude(false, 0.1F, 0, 1, 1));
        assertEquals(0, ViewBob.amplitude(true, 0.1F, 1, 1, 1), "full ADS");
        assertEquals(0, ViewBob.amplitude(true, 0, 0, 1, 1));
        assertEquals(1, ViewBob.amplitude(true, 0.1F, 0, 1, 1), 1e-6, "walking hip");
        assertEquals(0.5F, ViewBob.amplitude(true, 0.05F, 0, 1, 1), 1e-6);
        assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.amplitude(true, 0.1F, 0, ViewBob.ACTION_WEIGHT, 1), 1e-6);
        assertEquals(0.3F, ViewBob.amplitude(true, 0.1F, 0, 1, 0.3F), 1e-6, "stance");
    }

    /** World bob: walking and ADS none, sprint vanilla, continuous in both weights. */
    @Test
    void worldScaleSprintOnly() {
        assertEquals(0, ViewBob.scale(0, 0), "walking hip");
        assertEquals(0, ViewBob.scale(0, 1), "walking ADS");
        assertEquals(0, ViewBob.scale(1, 1), "sprint weight + full ADS");
        assertEquals(1, ViewBob.scale(1, 0), "sprinting");
        assertEquals(0.25F, ViewBob.scale(0.5F, 0.5F), 1e-6);
    }

    @Test
    void actionClipsAttenuateFireDoesNot() {
        for (GunAction a : new GunAction[]{GunAction.RELOAD_TACTICAL, GunAction.RELOAD_EMPTY, GunAction.DRAW,
                GunAction.INSPECT, GunAction.CYCLE, GunAction.LOAD_LOOP}) {
            assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.actionTarget(a), a::name);
        }
        assertEquals(1, ViewBob.actionTarget(null));
        assertEquals(1, ViewBob.actionTarget(GunAction.FIRE));
        assertEquals(1, ViewBob.actionTarget(GunAction.FIRE_LAST));
    }

    /** No step: one frame moves the weight < 15% of the gap; 5 tau reaches it. */
    @Test
    void attenuationIsSmooth() {
        float w = ViewBob.approach(1, ViewBob.ACTION_WEIGHT, 1 / 60F);
        assertTrue(w < 1 && 1 - w < 0.15F * (1 - ViewBob.ACTION_WEIGHT), () -> "one frame " + w);
        assertEquals(ViewBob.ACTION_WEIGHT, ViewBob.approach(1, ViewBob.ACTION_WEIGHT, 5 * ViewBob.TAU_S), 0.01);
    }

    /** Offset scales with amp (=> bob decay stops it without a snap); below vanilla's; zero amp => none. */
    @Test
    void swayBoundedAndScaled() {
        assertEquals(new Vector3f(), ViewBob.sway(1.3F, 0, 1, new Vector3f(1, 1, 1)));
        float maxFull = 0;
        float maxVanilla = 0;
        for (float walk = 0; walk < 4; walk += 0.01F) {
            Vector3f full = ViewBob.sway(walk, 1, 0, new Vector3f());
            Vector3f damp = ViewBob.sway(walk, ViewBob.ACTION_WEIGHT, 0, new Vector3f());
            assertEquals(full.length() * ViewBob.ACTION_WEIGHT, damp.length(), 1e-6);
            maxFull = Math.max(maxFull, full.length());
            maxVanilla = Math.max(maxVanilla, vanilla(walk, 0.1F).getTranslation(new Vector3f()).length());
            Vector3f sprint = ViewBob.sway(walk, 1, 1, new Vector3f());
            assertTrue(sprint.length() >= full.length() - 1e-7);
        }
        assertTrue(maxFull < 0.5F * maxVanilla, maxFull + " vs vanilla " + maxVanilla);
    }
}
