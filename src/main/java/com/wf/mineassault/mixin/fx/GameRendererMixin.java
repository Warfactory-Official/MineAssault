package com.wf.mineassault.mixin.fx;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wf.mineassault.fx.client.FrameEvents;
import com.wf.mineassault.view.Reticle;
import com.wf.mineassault.view.SpectateView;
import com.wf.mineassault.view.StrafeCamera;
import com.wf.mineassault.view.ViewBob;
import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.mineassault.view.ViewmodelRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import org.joml.Matrix4f;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.GameType;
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

    @Inject(method = "bobView", at = @At("RETURN"))
    private void mineassault$strafeCamera(PoseStack pose, float pt, CallbackInfo ci) {
        StrafeCamera.apply(pose, pt);
    }

    /** Vanilla draws no hand for a spectator; one watching a player who holds a gun gets that gun (SpectateView). */
    @ModifyExpressionValue(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType mineassault$spectatorHand(GameType mode) {
        return mode == GameType.SPECTATOR && SpectateView.target() != null ? GameType.SURVIVAL : mode;
    }

    /** GemRender flushes its HAND pass at the tail of {@code renderHandsWithItems}: gun depth is in. */
    @Inject(method = "renderItemInHand", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V"))
    private void mineassault$reticle(Camera camera, float partialTick, Matrix4f projection, CallbackInfo ci,
                                     @Local PoseStack pose) {
        ViewmodelRenderer.drawSpectated(pose, partialTick);
        Reticle.draw();
    }
}
