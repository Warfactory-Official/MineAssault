package com.wf.mineassault.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.norwood.ahf.client.body.AhfBody;
import com.wf.mineassault.client.view.ThirdPersonArmAdapter;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidArmorLayer.class)
abstract class HumanoidArmorLayerMixin {
    private static final String RENDER =
            "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V";

    @Inject(method = RENDER, at = @At("HEAD"))
    private void mineassault$arms(PoseStack pose, MultiBufferSource buffers, int light, LivingEntity entity, float a,
                                  float b, float c, float d, float e, float f, CallbackInfo ci) {
        ThirdPersonArmAdapter.armour(entity);
    }

    @Inject(method = RENDER, at = @At("RETURN"))
    private void mineassault$clear(PoseStack pose, MultiBufferSource buffers, int light, LivingEntity entity, float a,
                                   float b, float c, float d, float e, float f, CallbackInfo ci) {
        AhfBody.clear();
    }
}
