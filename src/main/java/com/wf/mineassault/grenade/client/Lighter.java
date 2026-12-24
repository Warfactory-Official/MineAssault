package com.wf.mineassault.grenade.client;

import com.wf.gemrender.direct.DirectPass;
import com.wf.gemrender.direct.DirectRenderer;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.GltfPose;
import com.wf.gemrender.gltf.NodeTable;
import com.wf.mineassault.MineAssault;
import com.wf.gemrender.texture.VariantUv;
import com.wf.gemrender.texture.Paint;
import com.wf.gemrender.direct.DrawLook;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.mineassault.grenade.GrenadeHandling;
import com.wf.mineassault.view.GunModels;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The flip-top lighter in the off hand while a wick is lit ({@code tools/lighter.py}), timed by ticks since it was
 * struck: lid flips open, one dry strike, the second catches, the flame is held to the wick, the lid snaps shut as the
 * hands part. The flame is {@link WickFx}'s shader.
 */
final class Lighter {
    private static final ResourceLocation MODEL = MineAssault.id("models/props/lighter.glb");
    private static final float SCALE = 1.55F;
    private static final float LID_AT = 3, LID_TICKS = 4, OPEN_DEG = 172;
    /** The dry strike; the one that catches is halfway through the lighting. */
    private static final float DRY_STRIKE = 8, STRIKE = GrenadeHandling.LIGHT_TICKS / 2F;
    private static final float SHUT_AT = GrenadeHandling.LIGHT_TICKS + 2, SHUT_TICKS = 3;
    /** Gone from the hand after this. */
    static final float GONE = GrenadeHandling.LIGHT_TICKS + 8;

    private static final Matrix4f M = new Matrix4f();
    private static final GltfPose.Scratch POSE = new GltfPose.Scratch();
    private static GemRenderGltfModel model;
    private static float[] scratch;
    private static Matrix4f[] palette;

    private Lighter() {
    }

    /** @param at case centre, view space; {@code t} ticks since struck */
    static void draw(Matrix4f view, Vector3fc at, float t, int light, MultiBufferSource buffers) {
        GemRenderGltfModel m = GunModels.model(MODEL);
        if (m == null) {
            return;
        }
        if (m != model) {
            model = m;
            scratch = m.layout().nodeTable().newScratch();
            palette = m.newPalette();
        }
        NodeTable table = m.layout().nodeTable();
        table.resetToRest(scratch);
        float open = smooth((t - LID_AT) / LID_TICKS);
        // a flick overshoots the stop and settles
        float swing = open + 0.09F * (float) Math.sin(Mth.PI * Math.clamp((t - LID_AT - LID_TICKS * 0.6F) / 3, 0F, 1F));
        float lid = swing * (1 - smooth((t - SHUT_AT) / SHUT_TICKS)) * OPEN_DEG;
        table.setRotation(scratch, table.slotOfName("lid"), new Quaternionf().rotationZ(lid * Mth.DEG_TO_RAD));
        float roll = smooth((t - DRY_STRIKE) / 1.5F) + smooth((t - STRIKE) / 1.5F);
        table.setRotation(scratch, table.slotOfName("wheel"), new Quaternionf().rotationZ(-roll * 2.4F));
        GltfPose.evaluate(m.layout(), scratch, palette, m.morphs(), null, POSE);
        // leaned in to the wick from the side, so the stick stays in sight
        M.set(view).translate(at.x(), at.y(), at.z()).rotateZ(-0.6F).rotateY(-0.35F).scale(SCALE);
        DirectRenderer.submitPalette(m, palette, null, M, light, OverlayTexture.NO_OVERLAY, 0xFFFFFFFF,
                DirectPass.HAND, VariantUv.NONE, TextureSlots.NONE, DrawLook.BODY, Paint.NONE, 0, null);
        if (!WickFx.ready()) {
            return;
        }
        boolean struck = t >= DRY_STRIKE && t < DRY_STRIKE + 1.5F || t >= STRIKE && t < STRIKE + 1.5F;
        if (struck) {
            WickFx.sparks(buffers, M, new Vector3f(0.0105F, 0.034F, 0.004F), 0.016F,
                    t < STRIKE ? 0.2F : 0.7F);
        }
        if (t >= STRIKE + 0.5F && t < SHUT_AT + 1) {
            // catches small, then stands up; a flame rises whatever the lighter's lean, so it is placed in view space
            float height = 0.034F * Math.clamp((t - STRIKE) / 3, 0.35F, 1F);
            Vector3f mouth = view.invert(new Matrix4f()).mul(M).transformPosition(new Vector3f(0, 0.0355F, 0.001F));
            WickFx.lighterFlame(buffers, view, mouth, height, 0.3F);
        }
    }

    private static float smooth(float t) {
        t = Math.clamp(t, 0F, 1F);
        return t * t * (3 - 2 * t);
    }
}
