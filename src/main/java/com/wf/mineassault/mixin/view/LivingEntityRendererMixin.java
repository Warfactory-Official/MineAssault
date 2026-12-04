package com.wf.mineassault.mixin.view;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wf.ahf.client.body.AhfBody;
import com.wf.mineassault.anim.client.ThirdPersonAnim;
import com.wf.mineassault.view.DrawProbe;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntityRenderer.class)
abstract class LivingEntityRendererMixin {
    /** Third-person solved arms around the model draw; rigging tests sample it. */
    @WrapOperation(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void mineassault$rigCheck(EntityModel<?> model, PoseStack pose, VertexConsumer vc, int light, int overlay,
                                      int color, Operation<Void> op, LivingEntity e, float yaw, float pt,
                                      PoseStack ps, MultiBufferSource buffers, int packedLight) {
        DrawProbe probe = DrawProbe.PROBE.get();
        if (model instanceof PlayerModel<?> pm) {
            probe.body(e, pose, pm, pt, false);
        }
        ThirdPersonArmAdapter.State arms = e instanceof Player player
                && model instanceof PlayerModel<?> playerModel
                ? ThirdPersonArmAdapter.prepare(player, playerModel, pose.last().pose(),
                ThirdPersonAnim.drawing() == player, ThirdPersonAnim.leftShoulder()) : null;
        ThirdPersonArmAdapter.drawing(arms == null ? null : e);
        if (arms != null) {
            arms.apply();
        }
        if (model instanceof PlayerModel<?> pm) {
            probe.body(e, pose, pm, pt, true);
        }
        if (arms == null) {
            op.call(model, pose, vc, light, overlay, color);
            return;
        }
        try {
            op.call(model, pose, vc, light, overlay, color);
        } finally {
            AhfBody.clear();
        }
    }
}
