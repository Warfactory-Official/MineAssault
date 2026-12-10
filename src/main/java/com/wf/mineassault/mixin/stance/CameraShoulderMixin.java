package com.wf.mineassault.mixin.stance;

import com.wf.mineassault.stance.client.ShoulderCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Before the detached zoom clip: the clip then runs from the shifted pivot. */
@Mixin(Camera.class)
public abstract class CameraShoulderMixin {

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @Inject(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"))
    private void mineassault$shoulder(BlockGetter level, Entity entity, boolean detached, boolean mirror,
                                      float partialTick, CallbackInfo ci) {
        if (!mirror && entity instanceof Player p) {
            Camera self = (Camera) (Object) this;
            setPosition(ShoulderCamera.pivot(p, self.getPosition(), self.getLeftVector(), partialTick));
        }
    }
}
