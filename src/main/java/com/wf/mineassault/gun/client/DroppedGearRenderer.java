package com.wf.mineassault.gun.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.mineassault.gun.DroppedGear;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import java.util.IdentityHashMap;
import java.util.Map;
import com.wf.mineassault.view.PackItemAppearance;
import com.wf.mineassault.view.PackItemBody;
import com.wf.mineassault.view.ItemExtensions;

/**
 * {@link DroppedGear}: the {@code GROUND} item render laid on its largest face (thinnest box axis vertical), resting
 * on the entity's feet, yaw from the UUID; no bob, no spin. Box = glTF idle body ({@link PackItemAppearance}) or the
 * flat sprite through the baked {@code GROUND} transform.
 */
public final class DroppedGearRenderer extends EntityRenderer<DroppedGear> {
    /** Flat item sprite, item units: 1 x 1 x 1/16 about the origin. */
    static final float[] SPRITE = {-0.5F, -0.5F, -1 / 32F, 0.5F, 0.5F, 1 / 32F};
    private final Matrix4f lie = new Matrix4f();
    /** Flat-sprite boxes per item; renderer rebuilt on resource reload. */
    private final Map<Item, float[]> sprites = new IdentityHashMap<>();

    public DroppedGearRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        shadowRadius = 0.15F;
    }

    /** Box (min xyz, max xyz) centred on x/z, thinnest axis turned vertical, bottom at y 0. */
    static Matrix4f lie(float[] box, Matrix4f out) {
        float dx = box[3] - box[0], dy = box[4] - box[1], dz = box[5] - box[2];
        out.identity();
        if (dx <= dy && dx <= dz) {
            out.translate(0, dx / 2, 0).rotateZ((float) Math.PI / 2);
        } else if (dz <= dy) {
            out.translate(0, dz / 2, 0).rotateX((float) -Math.PI / 2);
        } else {
            out.translate(0, dy / 2, 0);
        }
        return out.translate(-(box[0] + box[3]) / 2, -(box[1] + box[4]) / 2, -(box[2] + box[5]) / 2);
    }

    /** Degrees, stable per entity. */
    static float yaw(DroppedGear e) {
        return (e.getUUID().getLeastSignificantBits() & 0xFFFF) * (360F / 65536);
    }

    @Override
    public void render(DroppedGear e, float entityYaw, float pt, PoseStack pose, MultiBufferSource buffers,
                       int light) {
        ItemStack stack = e.getItem();
        if (stack.isEmpty()) {
            return;
        }
        float[] box = box(stack);
        if (box == null) {
            return;
        }
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(yaw(e)));
        pose.mulPose(lie(box, lie));
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.GROUND, light,
                OverlayTexture.NO_OVERLAY, pose, buffers, e.level(), e.getId());
        pose.popPose();
        super.render(e, entityYaw, pt, pose, buffers, light);
    }

    /** {@code GROUND}-frame box; null => glTF not loaded yet. */
    float[] box(ItemStack stack) {
        PackItemAppearance a = ItemExtensions.appearance(stack.getItem());
        if (a != null) {
            return a.groundBox(stack);
        }
        return sprites.computeIfAbsent(stack.getItem(), i -> spriteBox(stack));
    }

    static float[] spriteBox(ItemStack stack) {
        BakedModel m = Minecraft.getInstance().getItemRenderer().getModel(stack, null, null, 0);
        PoseStack p = new PoseStack();
        m.applyTransform(ItemDisplayContext.GROUND, p, false);
        return PackItemBody.box(p.last().pose(), SPRITE);
    }

    @Override
    public ResourceLocation getTextureLocation(DroppedGear e) {
        return InventoryMenu.BLOCK_ATLAS;
    }
}
