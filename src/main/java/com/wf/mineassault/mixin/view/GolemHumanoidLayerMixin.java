package com.wf.mineassault.mixin.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.mineassault.view.ThirdPersonArmAdapter;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Golem Core's humanoid layers (NTM: Continuum's armour) draw rigid pieces off the model parts: AHF's bent body and the solved arms are put on them for the layer
 * ({@link ThirdPersonArmAdapter#rigidArmsBegin}). Absent Golem Core this mixin applies to nothing.
 */
@Pseudo
@Mixin(targets = "dev.golem.core.render.CompatHumanoidLayer", remap = false)
abstract class GolemHumanoidLayerMixin {
    private static final String RENDER =
            "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/Entity;FFFFFF)V";

    @Inject(method = RENDER, at = @At("HEAD"), require = 0)
    private void mineassault$solvedArms(PoseStack pose, MultiBufferSource buffers, int light, Entity entity, float a, float b, float c, float d, float e,
                                        float f, CallbackInfo ci) {
        if (entity instanceof LivingEntity living) ThirdPersonArmAdapter.rigidArmsBegin(living, ((net.minecraft.client.renderer.entity.layers.RenderLayer<?, ?>) (Object) this).getParentModel());
    }

    @Inject(method = RENDER, at = @At("RETURN"), require = 0)
    private void mineassault$authoredArms(PoseStack pose, MultiBufferSource buffers, int light, Entity entity, float a, float b, float c, float d, float e,
                                          float f, CallbackInfo ci) {
        ThirdPersonArmAdapter.rigidArmsEnd();
    }
}
