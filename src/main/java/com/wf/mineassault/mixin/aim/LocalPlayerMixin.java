package com.wf.mineassault.mixin.aim;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.wf.mineassault.gun.client.LocalGun;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    @ModifyReturnValue(method = "canStartSprinting", at = @At("RETURN"))
    private boolean mineassault$noSprintInAds(boolean can) {
        return can && LocalGun.sprintAllowed();
    }
}
