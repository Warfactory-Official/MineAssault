package com.wf.mineassault.mixin.client;

import com.wf.mineassault.client.view.SpectateView;
import net.minecraft.client.renderer.ItemInHandRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class ItemInHandRendererMixin {
    /**
     * Flashback draws a spectated player's hands itself, through this method and with no RenderHandEvent: the gun
     * would appear a second time beside the one SpectateView draws.
     */
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void mineassault$spectatedGun(CallbackInfo ci) {
        if (SpectateView.target() != null) {
            ci.cancel();
        }
    }
}
