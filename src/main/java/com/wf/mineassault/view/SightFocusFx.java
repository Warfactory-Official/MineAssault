package com.wf.mineassault.view;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.direct.HandLayer;
import com.wf.gemrender.direct.SightFocus;
import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.MineAssault;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Aimed-iron legibility: {@link SightFocus} on the gun, edge vignette on the screen; both only while an iron sight is the aimed one. */
final class SightFocusFx {
    private static final float FRONT_RADIUS_M = 0.012F;
    private static final float FRONT_LIFT = 0.10F;
    private static final float REAR_KEEP = 0.8F;
    private static final float REAR_REACH_M = 0.03F;
    private static final float REAR_RADIUS_M = 0.04F;
    private static final int VIGNETTE_PX = 128;
    /** Clear inside this share of the half-diagonal, full beyond 1. */
    private static final float VIGNETTE_CLEAR = 0.45F;
    private static final ResourceLocation VIGNETTE = MineAssault.id("sight_vignette");

    private static final Vector3f FRONT = new Vector3f();
    private static final Vector3f REAR = new Vector3f();
    private static boolean iron;
    private static boolean registered;

    private SightFocusFx() {
    }

    static void gun(GunDef def, GunState s, GunRig rig, Matrix4f pose, Matrix4f[] palette, float ads) {
        var list = SightControl.list(def, s);
        iron = !list.isEmpty()
                && list.get(Math.clamp(SightControl.active(), 0, list.size() - 1)).path() == null;
        HandLayer.supersample(iron ? ClientConfig.GUN_SUPERSAMPLE.get() : 1);
        HandLayer.rearBlur(iron ? ClientConfig.REAR_BLUR.get().floatValue() : 0);
        float strength = ClientConfig.SIGHT_FOCUS.get().floatValue();
        if (!iron || strength <= 0 || rig.aim < 0 || rig.front < 0) {
            return;
        }
        palette[rig.front].getTranslation(FRONT).mulPosition(pose);
        palette[rig.aim].getTranslation(REAR).mulPosition(pose);
        SightFocus.set(FRONT, REAR, ads * strength, FRONT_RADIUS_M, FRONT_LIFT, REAR_KEEP, REAR_REACH_M, REAR_RADIUS_M);
    }

    static void onGui(RenderGuiEvent.Pre e) {
        float peak = ClientConfig.ADS_VIGNETTE.get().floatValue();
        Minecraft mc = Minecraft.getInstance();
        if (peak <= 0 || !iron || mc.options.hideGui || LocalGun.held() == null) {
            return;
        }
        float alpha = peak * Ease.smooth(LocalGun.ads(e.getPartialTick().getGameTimeDeltaPartialTick(false)));
        if (alpha <= 0.002F) {
            return;
        }
        if (!registered) {
            register();
        }
        GuiGraphics g = e.getGuiGraphics();
        RenderSystem.enableBlend();
        g.setColor(1, 1, 1, alpha);
        g.blit(VIGNETTE, 0, 0, g.guiWidth(), g.guiHeight(), 0, 0, VIGNETTE_PX, VIGNETTE_PX, VIGNETTE_PX, VIGNETTE_PX);
        g.setColor(1, 1, 1, 1);
    }

    private static void register() {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, VIGNETTE_PX, VIGNETTE_PX, false);
        for (int y = 0; y < VIGNETTE_PX; y++) {
            for (int x = 0; x < VIGNETTE_PX; x++) {
                float dx = (x + 0.5F) / VIGNETTE_PX * 2 - 1;
                float dy = (y + 0.5F) / VIGNETTE_PX * 2 - 1;
                float r = Mth.sqrt(dx * dx + dy * dy) / Mth.SQRT_OF_TWO;
                float t = Mth.clamp((r - VIGNETTE_CLEAR) / (1 - VIGNETTE_CLEAR), 0, 1);
                int a = Math.round(t * t * (3 - 2 * t) * 255);
                image.setPixelRGBA(x, y, a << 24);
            }
        }
        Minecraft.getInstance().getTextureManager().register(VIGNETTE, new DynamicTexture(image));
        registered = true;
    }
}
