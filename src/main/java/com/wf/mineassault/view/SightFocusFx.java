package com.wf.mineassault.view;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.gemrender.direct.HandLayer;
import com.wf.gemrender.direct.SightFocus;
import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.attach.EyeRelief;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.MineAssault;
import com.wf.wflib.sight.api.client.HousingBlur;
import dev.engine_room.flywheel.lib.util.ShadersModHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Aimed-iron legibility: {@link SightFocus} on the gun, edge vignette on the screen. Fitted sight aimed: gun out of focus by
 * distance ({@link #defocus}).
 */
public final class SightFocusFx {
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
    private static boolean fitted;
    /** Pupil radius, m, x share of the real defocus drawn. */
    private static final float DEFOCUS = 0.0015F * 0.4F;
    /** Largest blur radius, screen heights. */
    private static final float DEFOCUS_MAX = 0.01F;
    private static boolean registered;
    private static final ResourceLocation RING = MineAssault.id("magnifier_ring");
    private static final int RING_PX = 256;
    /** G33 rim radius, screen heights, {@link #RIM_AT_MM} behind it. */
    private static final float RIM = 0.3F, RIM_AT_MM = 80;
    /** Hole lost per relative relief error, as {@code ScopeMath.RELIEF_LOSS}; soft edge, rim radii. */
    private static final float RING_LOSS = 1.5F, RING_SOFT = 0.12F;
    /** Raised magnifier's black ring this frame: hole and rim, rim radii / screen heights; rim 0 => none. */
    private static float ringHole, ringRim;
    private static float ringDrawn = -1;

    private SightFocusFx() {
    }

    static void gun(GunDef def, GunState s, GunRig rig, Matrix4f pose, Matrix4f[] palette, float ads) {
        var list = SightControl.list(def, s);
        Sights.Sight sight = list.isEmpty() ? null : list.get(Math.clamp(SightControl.active(), 0, list.size() - 1));
        iron = sight != null && sight.path() == null;
        fitted = sight != null && !iron && !PipScope.fullscreen();
        EyeRelief relief = sight == null || sight.pip() || !s.magnifier() ? null : ViewmodelRenderer.relief(def, s, sight);
        float error = relief == null ? 0 : relief.error(relief.at());
        ringRim = error > 0.02F ? RIM * RIM_AT_MM / (relief.lens() - relief.at()) : 0;
        ringHole = Math.max(0, 1 - RING_LOSS * error);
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

    /** Hand depth in, hand projection set. */
    public static void defocus(float partialTick) {
        float k = (float) (ClientConfig.REAR_BLUR.get() / ClientConfig.REAR_BLUR.getDefault());
        float ads = LocalGun.held() == null ? 0 : Ease.smooth(LocalGun.ads(partialTick));
        if (!fitted || k <= 0 || ads <= 0 || ShadersModHelper.isShaderPackInUse()) {
            return;
        }
        HousingBlur.draw(k * ads * DEFOCUS, DEFOCUS_MAX, PipScope.lensPx());
    }

    static void onGui(RenderGuiEvent.Pre e) {
        float peak = ClientConfig.ADS_VIGNETTE.get().floatValue();
        Minecraft mc = Minecraft.getInstance();
        if (ringRim > 0 && !mc.options.hideGui && LocalGun.held() != null) {
            ring(e.getGuiGraphics(), Ease.smooth(LocalGun.ads(e.getPartialTick().getGameTimeDeltaPartialTick(false))));
        }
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

    private static void ring(GuiGraphics g, float alpha) {
        if (alpha <= 0.002F) {
            return;
        }
        if (ringHole != ringDrawn) {
            ringDrawn = ringHole;
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, RING_PX, RING_PX, false);
            for (int y = 0; y < RING_PX; y++) {
                for (int x = 0; x < RING_PX; x++) {
                    float dx = (x + 0.5F) / RING_PX * 2 - 1, dy = (y + 0.5F) / RING_PX * 2 - 1;
                    float r = Mth.sqrt(dx * dx + dy * dy);
                    float a = r > 1 ? 0 : Mth.clamp((r - ringHole) / RING_SOFT, 0, 1);
                    image.setPixelRGBA(x, y, Math.round(a * 255) << 24);
                }
            }
            Minecraft.getInstance().getTextureManager().register(RING, new DynamicTexture(image));
        }
        int r = Math.round(ringRim * g.guiHeight()), x = g.guiWidth() / 2 - r, y = g.guiHeight() / 2 - r;
        RenderSystem.enableBlend();
        g.setColor(1, 1, 1, alpha);
        g.blit(RING, x, y, 2 * r, 2 * r, 0, 0, RING_PX, RING_PX, RING_PX, RING_PX);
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
