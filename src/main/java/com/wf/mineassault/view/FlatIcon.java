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
}
