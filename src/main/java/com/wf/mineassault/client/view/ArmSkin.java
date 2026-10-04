package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.TextureSlots;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Suppresses legacy weapon-owned arm meshes; the player-owned viewmodel arm rig renders the skin separately. */
final class ArmSkin implements TextureSlots {
    // TODO(stage 6): replace this adapter with explicit arm-mesh filtering in DirectRenderer.
    @Nullable
    @Override
    public ResourceLocation texture(String slot) {
        return null;
    }
}
