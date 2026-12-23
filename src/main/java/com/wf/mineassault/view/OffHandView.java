package com.wf.mineassault.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wf.wflib.armor.api.shield.ShieldItem;
import com.wf.wflib.armor.api.shield.ShieldPose;
import com.wf.wflib.armor.api.shield.client.ShieldClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Item on the free left arm beside a one-handed gun, first person; view space (+X right, -Z ahead), metres. */
final class OffHandView {
    /** Gun clear of the raised plate's right edge. */
    static final float GUN_ASIDE = 0.12F;
    /** Vanilla left-hand item anchor, and the fist under it. */
    private static final Vector3fc ITEM = new Vector3f(-0.56F, -0.52F, -0.72F), FIST = new Vector3f(-0.47F, -0.56F, -0.60F);
    /** Lowered shield: top corner in the lower left. */
    private static final Vector3fc LOW = new Vector3f(-0.50F, -0.86F, -0.42F);
    private static final Quaternionf LOW_TURN = new Quaternionf().rotateY(0.9F).rotateZ(0.10F);
    /** Out of view below, while the hand works on the gun. */
    private static final float DROP = 0.75F;

    private static final PoseStack POSE = new PoseStack();
    private static final Matrix4f PLATE = new Matrix4f();
    private static final Vector3f CENTRE = new Vector3f();
    private static final Quaternionf TURN = new Quaternionf();

    private OffHandView() {
    }

    /** 0 lowered .. 1 raised, eased. */
    static float raise(AbstractClientPlayer p) {
        float v = ShieldClient.raise(p);
        return v * v * (3 - 2 * v);
    }

    /** Left wrist goal; {@code up} raise, {@code out} 0 = below the view .. 1 = held. */
    static void wrist(ItemStack stack, float up, float out, Vector3f wrist) {
        if (stack.getItem() instanceof ShieldItem item) {
            plate(item, up, out).transformPosition(ShieldPose.GRIP, wrist);
        } else {
            wrist.set(FIST).add(0, -DROP * (1 - out), 0);
        }
    }

    private static Matrix4f plate(ShieldItem item, float up, float out) {
        CENTRE.set((float) -ShieldPose.ASIDE, (float) (ShieldPose.TOP - item.plate().height() / 2),
                (float) -ShieldPose.AHEAD);
        CENTRE.lerp(LOW, 1 - up).add(0, -DROP * (1 - out), 0);
        TURN.set(LOW_TURN).slerp(new Quaternionf(), up);
        return PLATE.translationRotate(CENTRE.x, CENTRE.y, CENTRE.z, TURN);
    }

    static void draw(AbstractClientPlayer p, ItemStack stack, Matrix4fc base, float up, float out, int light) {
        if (out <= 0) {
            return;
        }
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        Matrix4f m = POSE.last().pose().set(base);
        if (stack.getItem() instanceof ShieldItem item) {
            m.mul(plate(item, up, out));
            normal(m);
            ShieldClient.draw(stack, POSE, buffers, light, p);
        } else {
            m.translate(ITEM.x(), ITEM.y() - DROP * (1 - out), ITEM.z());
            normal(m);
            Minecraft.getInstance().getItemRenderer().renderStatic(p, stack, ItemDisplayContext.FIRST_PERSON_LEFT_HAND,
                    true, POSE, buffers, p.level(), light, OverlayTexture.NO_OVERLAY, 0);
        }
        buffers.endBatch();
    }

    private static void normal(Matrix4f m) {
        POSE.last().normal().set(new Matrix3f(m).invert().transpose());
    }
}
