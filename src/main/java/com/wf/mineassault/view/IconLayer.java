package com.wf.mineassault.view;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wf.mineassault.MineAssault;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL33C;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Function;

/**
 * {@link ItemIcons} quads: rim light over a dark background, dark over a light one. The background under the pending
 * quads is copied as their batch is drawn.
 */
final class IconLayer extends RenderType {
    /** Background read around a rim pixel, screen px; {@code REACH} of the shader. */
    private static final int REACH = 6;

    private static final Function<ResourceLocation, RenderType> TYPES = Util.memoize(atlas -> create(
            "mineassault_item_icon", DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.QUADS, 1536, false, false,
            CompositeState.builder()
                    .setShaderState(new ShaderStateShard(() -> IconLayer.shader))
                    .setTextureState(new TextureStateShard(atlas, false, false))
                    .setTexturingState(new TexturingStateShard("mineassault_backdrop", IconLayer::copyBackdrop, () -> {
                    }))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .createCompositeState(false)));

    private static final Matrix4f CLIP = new Matrix4f();
    private static final Vector4f CORNER = new Vector4f();
    private static ShaderInstance shader;
    private static int backdrop;
    private static int width;
    private static int height;
    /** Bounds of the pending quads, target px. */
    private static float x0 = Float.POSITIVE_INFINITY;
    private static float y0 = Float.POSITIVE_INFINITY;
    private static float x1 = Float.NEGATIVE_INFINITY;
    private static float y1 = Float.NEGATIVE_INFINITY;

    private IconLayer() {
        super("", DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.QUADS, 0, false, false, () -> {
        }, () -> {
        });
    }

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterShadersEvent.class, e -> {
            try {
                e.registerShader(new ShaderInstance(e.getResourceProvider(), MineAssault.id("item_icon"),
                        DefaultVertexFormat.POSITION_TEX), s -> shader = s);
            } catch (IOException x) {
                throw new UncheckedIOException(x);
            }
        });
    }

    /** {@code size} cells wide about the cell's centre; {@code u, v} = top left in the atlas half, {@code span} down and right. */
    static void draw(PoseStack pose, MultiBufferSource buffers, ResourceLocation atlas, float size, float u, float v,
                     float span) {
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        Matrix4f m = pose.last().pose();
        float r = size / 2;
        // Ends the previous batch, possibly one of these quads: before any bounds are added.
        VertexConsumer c = buffers.getBuffer(TYPES.apply(atlas));
        CLIP.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(m);
        vertex(c, m, -r, -r, u, v - span);
        vertex(c, m, r, -r, u + span, v - span);
        vertex(c, m, r, r, u + span, v);
        vertex(c, m, -r, r, u, v);
        pose.popPose();
    }

    private static void vertex(VertexConsumer c, Matrix4f m, float x, float y, float u, float v) {
        c.addVertex(m, x, y, 0).setUv(u, v / 2);
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        CLIP.transformProject(CORNER.set(x, y, 0, 1));
        float px = (CORNER.x * 0.5F + 0.5F) * target.width;
        float py = (CORNER.y * 0.5F + 0.5F) * target.height;
        x0 = Math.min(x0, px);
        y0 = Math.min(y0, py);
        x1 = Math.max(x1, px);
        y1 = Math.max(y1, py);
    }

    private static void copyBackdrop() {
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        if (backdrop == 0) {
            backdrop = TextureUtil.generateTextureId();
        }
        if (width != target.width || height != target.height) {
            width = target.width;
            height = target.height;
            TextureUtil.prepareImage(backdrop, width, height);
        }
        int left = Math.max(0, (int) x0 - REACH);
        int bottom = Math.max(0, (int) y0 - REACH);
        int right = Math.min(width, (int) Math.ceil(x1) + REACH);
        int top = Math.min(height, (int) Math.ceil(y1) + REACH);
        if (right > left && top > bottom) {
            GlStateManager._bindTexture(backdrop);
            GL33C.glCopyTexSubImage2D(GL33C.GL_TEXTURE_2D, 0, left, bottom, left, bottom, right - left, top - bottom);
        }
        x0 = y0 = Float.POSITIVE_INFINITY;
        x1 = y1 = Float.NEGATIVE_INFINITY;
        RenderSystem.setShaderTexture(1, backdrop);
    }
}
