package com.wf.mineassault.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wf.mineassault.client.view.ViewBob;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @ModifyExpressionValue(method = "bobView", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Mth;lerp(FFF)F"))
    private float mineassault$bob(float bob, @Local(argsOnly = true) float pt) {
        return ViewBob.world(bob, pt);
    }
}
