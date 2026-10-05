package com.wf.mineassault.client.view;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPaletteLayout;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.texture.VariantUv;
import com.wf.mineassault.MineAssault;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * First-person player arms: skinned {@link #MODEL} ({@code tools/ma.py player-arms}), joints
 * {@code arm_{right,left}_{upper,lower}} (forearm + fist rigid) + {@code arm_{side}_fist} (= hand frame at the fist
 * end), frames +Y down the bone; segment lengths read from the rest pose. Wears the local player's skin through texture slots. Render thread.
 */
final class PlayerArms {
    static final ResourceLocation MODEL = MineAssault.id("models/arms/player_arms.glb");
    private static final String[] SIDES = {"right", "left"};

    /** Shoulder -> elbow; elbow -> fist end. */
    record Lengths(float upper, float forearm) { }

    private static PlayerArms cached;

    private final GemRenderGltfModel model;
    private final Matrix4f[] palette;
    private final Matrix4f[] rest;
    /** [side][upper, lower, fist] node slots. */
    private final int[][] joints = new int[2][3];
    final Lengths lengths;

    private PlayerArms(GemRenderGltfModel model) {
        this.model = model;
        palette = model.newPalette();
        rest = model.restPalette();
        NodeTable table = model.layout().nodeTable();
        String[] names = {"upper", "lower", "fist"};
        for (int side = 0; side < 2; side++) {
            for (int j = 0; j < 3; j++) {
                int slot = table.slotOfName("arm_" + SIDES[side] + "_" + names[j]);
                if (slot < 0) throw new IllegalStateException(MODEL + ": no node arm_" + SIDES[side] + "_" + names[j]);
                joints[side][j] = slot;
            }
        }
        lengths = new Lengths(table.restTranslation(joints[0][1], 1), table.restTranslation(joints[0][2], 1));
    }

    /** Null until loaded. */
    @Nullable
    static PlayerArms get() {
        GemRenderGltfModel m = GunModels.model(MODEL);
        if (m == null) return null;
        if (cached == null || cached.model != m) cached = new PlayerArms(m);
        return cached;
    }

    /** Joint globals of {@code side}, view space. */
    void pose(int side, Matrix4fc upper, Matrix4fc lower) {
        int[] j = joints[side];
        palette[j[0]].set(upper);
        palette[j[1]].set(lower);
        palette[j[2]].set(lower).translate(0, lengths.forearm(), 0);
    }

    /** Both arms in the local player's {@code skin}; a sleeve only while its layer shows. */
    void submit(Matrix4f base, int light, PlayerSkin skin, boolean rightSleeve, boolean leftSleeve) {
        for (GltfPaletteLayout.SkinBlock block : model.layout().skins()) {
            int[] slots = block.jointSlots();
            for (int k = 0; k < slots.length; k++) {
                palette[block.base() + k].set(palette[slots[k]]).mul(block.inverseBind()[k]);
            }
        }
        ResourceLocation texture = skin.texture();
        boolean slim = skin.model() == PlayerSkin.Model.SLIM;
        TextureSlots slots = slot -> slot.endsWith("_slim") != slim ? null
                : switch (slim ? slot.substring(0, slot.length() - "_slim".length()) : slot) {
                    case "player_arm" -> texture;
                    case "player_sleeve_right" -> rightSleeve ? texture : null;
                    case "player_sleeve_left" -> leftSleeve ? texture : null;
                    default -> throw new IllegalStateException(MODEL + ": unknown texture slot " + slot);
                };
        DirectRenderer.submit(model, palette, null, base, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF, DirectPass.HAND,
                VariantUv.NONE, Paint.NONE, 0, rest, slots);
    }
}
