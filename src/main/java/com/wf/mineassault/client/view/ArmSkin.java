package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.TextureSlots;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.jetbrains.annotations.Nullable;

/**
 * Player-skin texture slots of a gun model's arm meshes: wide or slim (slim player, model has slim meshes), each
 * sleeve while its layer is shown. Unbound slot => its meshes not drawn.
 */
final class ArmSkin implements TextureSlots {
    @Nullable
    private ResourceLocation skin;
    private boolean slim;
    private boolean left;
    private boolean right;

    void bind(AbstractClientPlayer p, GunRig rig) {
        if (!rig.skinnedArms) {
            skin = null;
            return;
        }
        skin = p.getSkin().texture();
        slim = rig.slimArms && p.getSkin().model() == PlayerSkin.Model.SLIM;
        left = p.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        right = p.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
    }

    @Nullable
    @Override
    public ResourceLocation texture(String slot) {
        boolean on = switch (slot) {
            case "player_arm" -> !slim;
            case "player_arm_slim" -> slim;
            case "player_sleeve_left" -> !slim && left;
            case "player_sleeve_right" -> !slim && right;
            case "player_sleeve_left_slim" -> slim && left;
            case "player_sleeve_right_slim" -> slim && right;
            default -> false;
        };
        return on ? skin : null;
    }
}
