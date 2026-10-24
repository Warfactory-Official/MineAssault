package com.wf.mineassault.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.norwood.ahf.client.body.AhfBody;
import com.wf.mineassault.client.third.PoseTrace;
import com.wf.mineassault.client.third.RigCheck;
import com.wf.mineassault.client.view.ThirdPersonArmAdapter;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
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
        if (PoseTrace.on() && model instanceof PlayerModel<?> pm) {
            PoseTrace.drawn(e, pose, pm, pt);
        }
        ThirdPersonArmAdapter.State arms = e instanceof net.minecraft.world.entity.player.Player player
                && model instanceof PlayerModel<?> playerModel
                ? ThirdPersonArmAdapter.prepare(player, playerModel, pose.last().pose()) : null;
        ThirdPersonArmAdapter.drawing(arms == null ? null : e);
        if (arms != null) {
            arms.apply();
        }
        // after the solved arms: as drawn
        if (RigCheck.on() && model instanceof PlayerModel<?> pm) {
            RigCheck.drawn(e, pose, pm, pt);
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
