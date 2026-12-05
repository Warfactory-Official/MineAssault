package com.wf.mineassault.mixin.aim;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.stance.client.StanceInput;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    /** Mouse look with a gun: zoom sensitivity + aim deadzone; lying look-up limit. */
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void mineassault$aim(LocalPlayer p, double yRot, double xRot, Operation<Void> op) {
        float before = p.getXRot();
        LocalGun.turn(p, yRot, xRot, op);
        StanceInput.limitLook(p, before);
    }
}
