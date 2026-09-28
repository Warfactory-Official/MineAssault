package com.wf.mineassault.client.view;

import com.wf.wflib.client.cam.FeedPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.item.AttachmentItem;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Muzzle flash: untextured burst, unlit. Position = {@code socket_muzzle}, else the drawn barrel tip ({@link #tip}).
 * MW {@code flashModel}: never drawn (black-keyed additive texture, opaque in GemRender) and never used as a position
 * (its node sits off the drawn barrel). Axis = shot direction; length = {@link #OF_GUN} of the gun body.
 */
public final class MuzzleFlash {
    static final float LENGTH = 1F;
    static final float RADIUS = 0.36F;
    /** Burst length / gun body length (MW M4 flash mesh 8.6 of 24 units). */
    public static final float OF_GUN = 0.35F;
    /** Forward face = the box's corners within this fraction of its extent of the most forward one. */
    static final float TIP_BAND = 0.25F;
    /** Bore height on the forward face, fraction bottom -> top (M4 fitted). */
    static final float BORE = 0.75F;
    private static final Matrix4f M = new Matrix4f();
    private static final Matrix4f P = new Matrix4f();
    private static final Matrix4f Q = new Matrix4f();
    private static final Vector3f F = new Vector3f();
    private static final Vector3f U = new Vector3f();
    private static final Vector3f S = new Vector3f();
    private static final float[] BOX = new float[6];
    /** Third-person flashes this frame: world x y z, then direction x y z + length. */
    private static double[] qPos = new double[3 * 8];
    private static float[] qDir = new float[4 * 8];
    private static int queued;

    private MuzzleFlash() {
    }

    public static boolean hidden(GunDef def, GunState s) {
        if (def.flash() == GunDef.Flash.NONE) {
            return true;
        }
        for (Holder<Item> a : s.attachments().values()) {
            if (a.value() instanceof AttachmentItem ai && ai.def().hideFlash()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drawn barrel tip, model space: on the posed bound box longest along {@code dir} (receiver + barrel; never a parked
     * reload mag off the gun), the centre of its most forward face, raised along {@code up} to {@link #BORE} of the
     * face height (an AABB face spans stock to magazine; the bore sits high). Slot {@code exclude} skipped. Returns
     * that box's length along {@code dir} (flash size).
     */
    public static float tip(SkinnedBounds b, Matrix4f[] palette, int exclude, Vector3f dir, Vector3f up,
                            Vector3f out) {
        int best = -1;
        float bestLen = -1;
        for (int i = 0; i < b.size(); i++) {
            if (b.slot(i) == exclude) {
                continue;
            }
            Matrix4f m = palette[b.slot(i)];
            b.box(i, BOX);
            float max = Float.NEGATIVE_INFINITY, min = Float.POSITIVE_INFINITY;
            for (int c = 0; c < 8; c++) {
                float d = corner(m, c).dot(dir);
                max = Math.max(max, d);
                min = Math.min(min, d);
            }
            if (max - min > bestLen) {
                bestLen = max - min;
                best = i;
            }
        }
        Matrix4f m = palette[b.slot(best)];
        b.box(best, BOX);
        float front = Float.NEGATIVE_INFINITY, top = Float.NEGATIVE_INFINITY, bottom = Float.POSITIVE_INFINITY;
        for (int c = 0; c < 8; c++) {
            Vector3f p = corner(m, c);
            front = Math.max(front, p.dot(dir));
            top = Math.max(top, p.dot(up));
            bottom = Math.min(bottom, p.dot(up));
        }
        out.zero();
        int n = 0;
        for (int c = 0; c < 8; c++) {
            if (corner(m, c).dot(dir) >= front - bestLen * TIP_BAND) {
                out.add(S);
                n++;
            }
        }
        out.div(n);
        float lift = bottom + (top - bottom) * BORE - out.dot(up);
        out.fma(lift, up);
        return bestLen;
    }

    private static Vector3f corner(Matrix4f m, int c) {
        return m.transformPosition(BOX[(c & 1) != 0 ? 3 : 0], BOX[(c & 2) != 0 ? 4 : 1], BOX[(c & 4) != 0 ? 5 : 2], S);
    }

    /**
     * Drawn now, alpha-blended, depth-tested, no depth write (the gun, flushed after, occludes it). A
     * {@code MultiBufferSource} batch (hand pass or item render) drew nothing in the harness client, additive or alpha,
     * in-event or at endBatch; an immediate draw does.
     */
    public static void drawNow(float ox, float oy, float oz, float fx, float fy, float fz, float scale) {
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        draw(ox, oy, oz, fx, fy, fz, scale, bb);
        upload(bb);
    }

    private static void upload(BufferBuilder bb) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        BufferUploader.drawWithShader(bb.buildOrThrow());
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /**
     * Third person, from inside the item draw (neither a buffer batch nor an immediate draw there showed): world
     * position, drawn at {@code AFTER_PARTICLES} as {@link #drawNow} (a {@code lightning} batch there drew nothing).
     */
    public static void queue(double x, double y, double z, float fx, float fy, float fz, float scale) {
        if (3 * queued == qPos.length) {
            qPos = java.util.Arrays.copyOf(qPos, qPos.length * 2);
            qDir = java.util.Arrays.copyOf(qDir, qDir.length * 2);
        }
        qPos[3 * queued] = x;
        qPos[3 * queued + 1] = y;
        qPos[3 * queued + 2] = z;
        qDir[4 * queued] = fx;
        qDir[4 * queued + 1] = fy;
        qDir[4 * queued + 2] = fz;
        qDir[4 * queued + 3] = scale;
        queued++;
    }

    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || queued == 0) {
            return;
        }
        Vec3 cam = e.getCamera().getPosition();
        Matrix4f view = e.getPoseStack().last().pose();
        BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < queued; i++) {
            F.set(qDir[4 * i], qDir[4 * i + 1], qDir[4 * i + 2]).normalize();
            U.set(Math.abs(F.y) > 0.9F ? 1 : 0, Math.abs(F.y) > 0.9F ? 0 : 1, 0);
            S.set(F).cross(U).normalize();
            U.set(S).cross(F).normalize();
            M.set(view).mul(Q.set(F.x, F.y, F.z, 0, U.x, U.y, U.z, 0, S.x, S.y, S.z, 0,
                    (float) (qPos[3 * i] - cam.x), (float) (qPos[3 * i + 1] - cam.y), (float) (qPos[3 * i + 2] - cam.z),
                    1).scale(qDir[4 * i + 3]));
            burst(M, bb);
        }
        if (!FeedPass.active()) {
            // Scope pass (first in the frame) draws them too; main view consumes.
            queued = 0;
        }
        upload(bb);
    }

    /** Burst at {@code (ox, oy, oz)} along {@code (fx, fy, fz)} (any length), pose space, {@code scale} long. */
    static void draw(float ox, float oy, float oz, float fx, float fy, float fz, float scale,
                            VertexConsumer vc) {
        F.set(fx, fy, fz).normalize();
        U.set(Math.abs(F.y) > 0.9F ? 1 : 0, Math.abs(F.y) > 0.9F ? 0 : 1, 0);
        S.set(F).cross(U).normalize();
        U.set(S).cross(F).normalize();
        M.set(F.x, F.y, F.z, 0, U.x, U.y, U.z, 0, S.x, S.y, S.z, 0, ox, oy, oz, 1).scale(scale);
        burst(M, vc);
    }

    /** Side petals in 3 planes through the barrel (+x) + a 6-petal star facing down it. */
    static void burst(Matrix4f at, VertexConsumer vc) {
        Matrix4f m = P;
        for (int i = 0; i < 3; i++) {
            m.set(at).rotateX(i * (float) Math.PI / 3);
            vc.addVertex(m, 0, -RADIUS * 0.45F, 0).setColor(1F, 0.6F, 0.15F, 0.2F);
            vc.addVertex(m, 0, 0, 0).setColor(1F, 0.95F, 0.75F, 1F);
            vc.addVertex(m, 0, RADIUS * 0.45F, 0).setColor(1F, 0.6F, 0.15F, 0.2F);
            vc.addVertex(m, LENGTH, 0, 0).setColor(1F, 0.5F, 0.1F, 0F);
        }
        for (int i = 0; i < 6; i++) {
            m.set(at).rotateX(i * (float) Math.PI / 3);
            vc.addVertex(m, 0.02F, 0, 0).setColor(1F, 0.97F, 0.85F, 1F);
            vc.addVertex(m, 0.02F, RADIUS * 0.35F, -RADIUS * 0.2F).setColor(1F, 0.8F, 0.35F, 0.9F);
            vc.addVertex(m, 0.02F, RADIUS, 0).setColor(1F, 0.55F, 0.1F, 0.1F);
            vc.addVertex(m, 0.02F, RADIUS * 0.35F, RADIUS * 0.2F).setColor(1F, 0.8F, 0.35F, 0.9F);
        }
    }
}
