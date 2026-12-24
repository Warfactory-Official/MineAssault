package com.wf.mineassault.fx.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.SemanticInterface;
import com.wf.mineassault.pack.SemanticRig;
import com.wf.mineassault.pack.def.Laser;
import com.wf.mineassault.view.ViewmodelRenderer;
import com.wf.mineassault.view.WeaponPose;
import com.wf.wflib.cam.api.client.FeedPass;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Lasers: world ray from each emitter node's -Z, beam faded emitter -> hit, dot billboard on the hit (level pass, world
 * depth; offscreen passes too: dot in a PiP picture). First person: emitters in main camera view space (-Z forward;
 * {@code Camera.rotation()} is +Z forward => {@link WeaponPose#camera}) from the last
 * hand frame, placed with this frame's camera (no lag on turns). Third person: camera-relative emitters queued by the
 * held-item draw of the same pass.
 */
public final class LaserRender {
    /** Beam half-width, blocks; dot angular radius, rad (clamped). */
    static final float BEAM_HALF = 0.0025F, DOT_RAD = 0.005F, DOT_MIN = 0.02F, DOT_MAX = 0.4F;
    static final float BEAM_ALPHA = 0.55F, BEAM_END_ALPHA = 0.04F;
    /** Dot sits this far off the surface toward the emitter, blocks. */
    static final double DOT_LIFT = 0.01;

    private record Emitter(Vector3f at, Vector3f dir, int color, float range, @Nullable Entity owner) {
    }

    /** First person, main camera view space (hand frame N; every level pass of frame N + 1, cleared by the main one). */
    private static final List<Emitter> VIEW = new ArrayList<>();
    /** Camera-relative world, this frame. */
    private static final List<Emitter> WORLD = new ArrayList<>();
    /** Harness: emitters queued since the last main pass; emitters drawn by it. */
    static int emitted, drawn;
    /** Harness: last beam, camera-relative {from xyz, to xyz}; hit kind. */
    static final float[] LAST = new float[6];
    static boolean lastSurface;
    static int lastView, lastWorld;

    private LaserRender() {
    }

    /** {@code toSpace}: model -> view space ({@code view}) or camera-relative world. */
    public static void emit(SemanticRig rig, Matrix4f[] palette, Matrix4fc toSpace, Laser laser, boolean view,
                            @Nullable Entity owner) {
        for (SemanticInterface emitter : rig.interfaces(RigRole.LASER)) {
            Matrix4f m = new Matrix4f(toSpace).mul(palette[emitter.require(RigRole.LASER).nodeSlot()]);
            Emitter e = new Emitter(m.getTranslation(new Vector3f()), m.transformDirection(new Vector3f(0, 0, -1))
                    .normalize(), laser.color(), laser.range(), owner);
            if (view) {
                e.at.z *= ViewmodelRenderer.worldDepth();
            }
            (view ? VIEW : WORLD).add(e);
            emitted++;
        }
    }

    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean main = !FeedPass.active();
        if (mc.level != null && (!VIEW.isEmpty() || !WORLD.isEmpty())) {
            Camera cam = e.getCamera();
            Camera eye = mc.gameRenderer.getMainCamera();
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            VertexConsumer vc = buffers.getBuffer(RenderType.lightning());
            PoseStack.Pose pose = e.getPoseStack().last();
            Quaternionf view = WeaponPose.camera(eye.getYRot(), eye.getXRot(), eye.getRoll(), new Quaternionf());
            for (Emitter em : VIEW) {
                Vector3f at = new Vector3f(em.at).rotate(view);
                Vector3f dir = new Vector3f(em.dir).rotate(view);
                draw(mc, cam, mc.player, eye.getPosition().add(at.x, at.y, at.z), dir, em, vc, pose);
            }
            for (Emitter em : WORLD) {
                draw(mc, cam, em.owner, cam.getPosition().add(em.at.x, em.at.y, em.at.z), em.dir, em, vc, pose);
            }
            buffers.endBatch(RenderType.lightning());
        }
        if (main) {
            drawn = VIEW.size() + WORLD.size();
            lastView = VIEW.size();
            lastWorld = WORLD.size();
            emitted = 0;
            VIEW.clear();
        }
        WORLD.clear();
    }

    /** {@code from}, {@code dir}: world. */
    private static void draw(Minecraft mc, Camera cam, @Nullable Entity owner, Vec3 from, Vector3f dir, Emitter em,
                             VertexConsumer vc, PoseStack.Pose pose) {
        Vec3 c = cam.getPosition();
        Vec3 to = from.add(dir.x * em.range, dir.y * em.range, dir.z * em.range);
        HitResult block = mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                owner == null ? CollisionContext.empty() : CollisionContext.of(owner)));
        Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
        boolean surface = block.getType() != HitResult.Type.MISS;
        double best = end.distanceToSqr(from);
        for (Entity x : mc.level.getEntities(owner, new AABB(from, end).inflate(1),
                t -> !t.isSpectator() && t.isPickable() && t != owner)) {
            Vec3 p = x.getBoundingBox().inflate(x.getPickRadius()).clip(from, end).orElse(null);
            if (p != null && p.distanceToSqr(from) < best) {
                best = p.distanceToSqr(from);
                end = p;
                surface = true;
            }
        }
        LAST[0] = (float) (from.x - c.x);
        LAST[1] = (float) (from.y - c.y);
        LAST[2] = (float) (from.z - c.z);
        LAST[3] = (float) (end.x - c.x);
        LAST[4] = (float) (end.y - c.y);
        LAST[5] = (float) (end.z - c.z);
        lastSurface = surface;
        float r = (em.color >> 16 & 255) / 255F, g = (em.color >> 8 & 255) / 255F, b = (em.color & 255) / 255F;
        Vector3f a = new Vector3f((float) (from.x - c.x), (float) (from.y - c.y), (float) (from.z - c.z));
        Vector3f z = new Vector3f((float) (end.x - c.x), (float) (end.y - c.y), (float) (end.z - c.z));
        Vector3f axis = new Vector3f(z).sub(a);
        Vector3f side = new Vector3f(axis).cross(new Vector3f(a).add(z).mul(0.5F)).normalize(BEAM_HALF);
        if (side.isFinite()) {
            quad(vc, pose, a, z, side, r, g, b, BEAM_ALPHA, BEAM_END_ALPHA);
            Vector3f up = new Vector3f(axis).cross(side).normalize(BEAM_HALF);
            quad(vc, pose, a, z, up, r, g, b, BEAM_ALPHA, BEAM_END_ALPHA);
        }
        if (!surface) {
            return;
        }
        Vector3f dot = new Vector3f(z).sub(new Vector3f(dir).mul((float) DOT_LIFT));
        float size = Math.clamp(dot.length() * DOT_RAD, DOT_MIN, DOT_MAX);
        Vector3f right = new Vector3f(1, 0, 0).rotate(cam.rotation()).mul(size);
        Vector3f upv = new Vector3f(0, 1, 0).rotate(cam.rotation()).mul(size);
        billboard(vc, pose, dot, right, upv, r, g, b, 1);
        billboard(vc, pose, dot, right.mul(0.45F), upv.mul(0.45F), 1, 1, 1, 0.9F);
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose pose, Vector3f a, Vector3f b, Vector3f side, float r,
                             float g, float bl, float alphaA, float alphaB) {
        vc.addVertex(pose, a.x - side.x, a.y - side.y, a.z - side.z).setColor(r, g, bl, alphaA);
        vc.addVertex(pose, a.x + side.x, a.y + side.y, a.z + side.z).setColor(r, g, bl, alphaA);
        vc.addVertex(pose, b.x + side.x, b.y + side.y, b.z + side.z).setColor(r, g, bl, alphaB);
        vc.addVertex(pose, b.x - side.x, b.y - side.y, b.z - side.z).setColor(r, g, bl, alphaB);
    }

    private static void billboard(VertexConsumer vc, PoseStack.Pose pose, Vector3f c, Vector3f right, Vector3f up,
                                  float r, float g, float b, float alpha) {
        vc.addVertex(pose, c.x - right.x - up.x, c.y - right.y - up.y, c.z - right.z - up.z).setColor(r, g, b, alpha);
        vc.addVertex(pose, c.x + right.x - up.x, c.y + right.y - up.y, c.z + right.z - up.z).setColor(r, g, b, alpha);
        vc.addVertex(pose, c.x + right.x + up.x, c.y + right.y + up.y, c.z + right.z + up.z).setColor(r, g, b, alpha);
        vc.addVertex(pose, c.x - right.x + up.x, c.y - right.y + up.y, c.z - right.z + up.z).setColor(r, g, b, alpha);
    }
}
