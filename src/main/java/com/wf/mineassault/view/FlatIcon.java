package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/** Unit-cell quad of a texture, for custom renderers of items that also have a flat look. */
final class FlatIcon {
    private FlatIcon() {
    }

    static void draw(PoseStack pose, MultiBufferSource buffers, ResourceLocation texture, int light, int overlay) {
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        Matrix4f m = pose.last().pose();
        VertexConsumer v = buffers.getBuffer(RenderType.entityTranslucent(texture));
        v.addVertex(m, -0.5F, -0.5F, 0).setColor(-1).setUv(0, 1).setOverlay(overlay)
                .setLight(light).setNormal(0, 0, 1);
        v.addVertex(m, 0.5F, -0.5F, 0).setColor(-1).setUv(1, 1).setOverlay(overlay)
                .setLight(light).setNormal(0, 0, 1);
        v.addVertex(m, 0.5F, 0.5F, 0).setColor(-1).setUv(1, 0).setOverlay(overlay)
                .setLight(light).setNormal(0, 0, 1);
        v.addVertex(m, -0.5F, 0.5F, 0).setColor(-1).setUv(0, 0).setOverlay(overlay)
                .setLight(light).setNormal(0, 0, 1);
        pose.popPose();
    }

    /** As stored, {@code size} cells wide about the cell's centre; {@code u, v} = top left, {@code span} down and right. */
    static void unshaded(PoseStack pose, MultiBufferSource buffers, ResourceLocation texture, int light, float size,
                         float u, float v, float span) {
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        Matrix4f m = pose.last().pose();
        float r = size / 2;
        VertexConsumer c = buffers.getBuffer(RenderType.text(texture));
        c.addVertex(m, -r, -r, 0).setColor(-1).setUv(u, v - span).setLight(light);
        c.addVertex(m, r, -r, 0).setColor(-1).setUv(u + span, v - span).setLight(light);
        c.addVertex(m, r, r, 0).setColor(-1).setUv(u + span, v).setLight(light);
        c.addVertex(m, -r, r, 0).setColor(-1).setUv(u, v).setLight(light);
        pose.popPose();
    }
}
