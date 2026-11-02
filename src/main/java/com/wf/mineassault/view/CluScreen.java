package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wf.mineassault.gun.GunItem;
import com.wf.mineassault.gun.client.GunKeys;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.guided.client.GuidedClient;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** Fullscreen picture of a {@code sight.fullscreen} optic: black frame, mode buttons, key hints. */
public final class CluScreen {
    private static final int OFF = 0xFF6A6A6A;
    private static final int ON = 0xFF3CE05A;
    private static final int SEEK = 0xFFE8E070;
    private static final int LOCK = 0xFFFF3030;
    private static final int SEGMENTS = 40;
    /** Picture half-width / half-height, share of GUI height (width capped at 0.36 of GUI width). */
    private static final float HALF_W = 0.55F;
    private static final float HALF_H = 0.37F;
    /** Picture edge fade, share of the half-height. */
    private static final float FADE = 0.14F;

    private CluScreen() {
    }

    /** Hotbar hidden behind the picture. */
    public static void onLayer(RenderGuiLayerEvent.Pre e) {
        if (e.getName().equals(VanillaGuiLayers.HOTBAR) && PipScope.fullscreen()
                && LocalGun.ads(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false)) >= 0.98F) {
            e.setCanceled(true);
        }
    }

    public static void onGui(RenderGuiEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        GunItem held = LocalGun.held();
        if (p == null || held == null || !PipScope.fullscreen() || mc.options.hideGui) {
            return;
        }
        float ads = LocalGun.ads(e.getPartialTick().getGameTimeDeltaPartialTick(false));
        GuiGraphics g = e.getGuiGraphics();
        int w = g.guiWidth();
        int h = g.guiHeight();
        g.fill(0, 0, w, h, Mth.clamp((int) ((ads - 0.5F) * 510), 0, 255) << 24);
        if (ads < 0.98F) {
            return;
        }
        g.flush();
        float k = (float) mc.getWindow().getGuiScale();
        float rx = Math.min(h * HALF_W, w * 0.36F);
        float ry = Math.min(h * HALF_H, rx * HALF_H / HALF_W);
        PipScope.screen(w / 2F * k, h / 2F * k, rx * k, ry * k);
        fade(w / 2F, h / 2F, rx, ry);
        float br = h * 0.062F;
        GunDef.FireMode mode = LocalGun.state(p.getMainHandItem()).mode();
        int lock = GuidedClient.lockState();
        int level = PipScope.level();
        boolean ir = PipScope.sensor != null;
        button(g, "DAY", w * 0.20F, h * 0.075F, br, !ir ? ON : OFF);
        button(g, "IR", w * 0.35F, h * 0.075F, br, ir ? ON : OFF);
        button(g, "WFOV", w * 0.50F, h * 0.075F, br, level == 0 ? ON : OFF);
        button(g, "NFOV", w * 0.65F, h * 0.075F, br, level == 1 ? ON : OFF);
        button(g, "SEEK", w * 0.80F, h * 0.075F, br, lock == 2 ? LOCK : lock == 1 ? SEEK : OFF);
        button(g, "CLU", w * 0.12F, h * 0.5F, br, ON);
        button(g, "TOP", w * 0.88F, h * 0.36F, br, mode == GunDef.FireMode.TOP ? ON : OFF);
        button(g, "DIR", w * 0.88F, h * 0.64F, br, mode == GunDef.FireMode.DIRECT ? ON : OFF);
        Component hint = Component.empty().append(GunKeys.MODE.getTranslatedKeyMessage()).append(" TOP/DIR   ")
                .append(GunKeys.SENSOR.getTranslatedKeyMessage()).append(" DAY/IR   ")
                .append(GunKeys.ZOOM.getTranslatedKeyMessage()).append(" FOV");
        g.drawCenteredString(mc.font, hint, w / 2, (int) (h * 0.94F), OFF);
    }

    /** Edge fade of the picture rectangle, black outward. */
    private static void fade(float cx, float cy, float rx, float ry) {
        float f = ry * FADE;
        float x0 = cx - rx, x1 = cx + rx, y0 = cy - ry, y1 = cy + ry;
        strip(x0, y0, x1, y0 + f, 255, 255, 0, 0);
        strip(x0, y1 - f, x1, y1, 0, 0, 255, 255);
        strip(x0, y0, x0 + f, y1, 255, 0, 0, 255);
        strip(x1 - f, y0, x1, y1, 0, 255, 255, 0);
    }

    /** Quad alpha at corners tl, tr, br, bl. */
    private static void strip(float x0, float y0, float x1, float y1, int tl, int tr, int br, int bl) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        b.addVertex(x0, y0, 0).setColor(0, 0, 0, tl);
        b.addVertex(x0, y1, 0).setColor(0, 0, 0, bl);
        b.addVertex(x1, y1, 0).setColor(0, 0, 0, br);
        b.addVertex(x1, y0, 0).setColor(0, 0, 0, tr);
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.disableBlend();
    }

    private static void button(GuiGraphics g, String label, float cx, float cy, float r, int argb) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_STRIP,
                DefaultVertexFormat.POSITION_COLOR);
        float in = r - Math.max(1.5F, r * 0.07F);
        for (int i = 0; i <= SEGMENTS; i++) {
            double t = 2 * Math.PI * i / SEGMENTS;
            float c = (float) Math.cos(t);
            float s = (float) Math.sin(t);
            b.addVertex(cx + c * in, cy + s * in, 0).setColor(argb);
            b.addVertex(cx + c * r, cy + s * r, 0).setColor(argb);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        float scale = r / 17;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 0);
        pose.scale(scale, scale, 1);
        g.drawCenteredString(Minecraft.getInstance().font, label, 0, -4, argb);
        pose.popPose();
    }
}
