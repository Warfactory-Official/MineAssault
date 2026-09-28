package com.wf.mineassault.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wf.mineassault.MineAssault;
import com.wf.mineassault.net.PackHints;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.handlers.ClientPayloadHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;

@Mixin(ClientPayloadHandler.class)
abstract class ClientPayloadHandlerMixin {
    /** ordinal 1 = {@code server-with-unknown-keys}. */
    @ModifyExpressionValue(method = "handle(Lnet/neoforged/neoforge/network/payload/FrozenRegistrySyncCompletedPayload;Lnet/neoforged/neoforge/network/handling/IPayloadContext;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;translatable(Ljava/lang/String;[Ljava/lang/Object;)Lnet/minecraft/network/chat/MutableComponent;", ordinal = 1))
    private static MutableComponent mineassault$packHint(MutableComponent original,
                                                         @Local Set<ResourceKey<?>> keysUnknownToClient) {
        return original.append(PackHints.hint(keysUnknownToClient, ModList.get()::isLoaded,
                MineAssault.content().packs()));
    }
}
