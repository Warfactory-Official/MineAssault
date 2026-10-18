package com.wf.mineassault.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wf.mineassault.client.FrameEvents;
import com.wf.mineassault.client.view.Reticle;
import com.wf.mineassault.client.view.ViewBob;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Unique
    private boolean mineassault$frameSynthesised;

    /** {@code render} called outside {@code Minecraft.runTick} (Flashback export): post the frame events it skips. */
    @Inject(method = "render", at = @At("HEAD"))
    private void mineassault$frameBegin(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        mineassault$frameSynthesised = FrameEvents.begin(delta);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void mineassault$frameEnd(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        FrameEvents.end(mineassault$frameSynthesised, delta);
        mineassault$frameSynthesised = false;
    }

    @ModifyExpressionValue(method = "bobView", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Mth;lerp(FFF)F"))
    private float mineassault$bob(float bob, @Local(argsOnly = true) float pt) {
        return ViewBob.world(bob, pt);
    }

    /** GemRender flushes its HAND pass at the tail of {@code renderHandsWithItems}: gun depth is in. */
    @Inject(method = "renderItemInHand", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V"))
    private void mineassault$reticle(CallbackInfo ci) {
        Reticle.draw();
    }
}
