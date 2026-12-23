package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.view.debug.ViewObservers;
import com.wf.wflib.sight.api.client.ReticleMath;
import com.wf.wflib.sight.api.client.ReticleTextures;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.util.List;
import java.util.Locale;

/**
 * Non-PiP sight reticle ({@code sight.reticle}), collimated: image at infinity along the active sight's axis as drawn
 * (animation included), angular size {@code reticleSize}, drawn on the sight's window disc (lens node bounds, else a
 * circle about the axis inscribed in the sight bounds at its front) => visible only through the window, off-axis eye
 * => clipped. Geometry from the hand event ({@link #hand}); drawn after GemRender's HAND flush ({@link #draw}), depth
 * tested against the gun, not written. {@code collimated: false} (etched): image on the window plane about the axis x
 * plane point at full ADS, width {@code reticleSize} from that eye => parallax, scales with eye distance. Rangefinder
 * readout on the window plane below the axis. Render thread.
 */
public final class Reticle {
    private static final int SEGMENTS = 48;
    /** Window plane pulled toward the eye: coplanar lens / rim faces pass the depth test. */
    private static final float PULL = 0.995F;
    /** Rangefinder readout centre (right of the lower post), glyph line height; window angular radii. */
    private static final float LABEL_X = 0.3F, LABEL_Y = 0.5F, LABEL_H = 0.24F;
    @Nullable
    private static String label;
    private static final Matrix4f LABEL_POSE = new Matrix4f();
    private static float labelH;
    /** GPU timestamp pairs in flight. */
    private static final int FRAMES = 4;

    private static final Matrix4f VMF = new Matrix4f();
    private static final Matrix4f D = new Matrix4f();
    private static final Matrix4f G = new Matrix4f();
    private static final Matrix4f FL = new Matrix4f();
    private static final Vector3f C = new Vector3f();
    private static final Vector3f U = new Vector3f();
    private static final Vector3f V = new Vector3f();
    private static final Vector3f A = new Vector3f();
    private static final Vector3f X = new Vector3f();
    private static final Vector3f Y = new Vector3f();
    private static final Vector3f Q = new Vector3f();
    private static final Vector3f LO = new Vector3f();
    private static final Vector3f HI = new Vector3f();
    private static final Vector3f[] H = {new Vector3f(), new Vector3f(), new Vector3f()};
    private static final float[] BOX = new float[6];
    private static final float[] UV = new float[2];
    private static final float[] FLEX = new float[2];

    // Window in F of the last sight: constant while model, sight, F and the mount's reference frame are.
    @Nullable
    private static GemRenderGltfModel cModel;
    @Nullable
    private static AttachmentDef.Sight cSight;
    private static final Matrix4f C_VMF = new Matrix4f();
    private static final Matrix4f C_REF = new Matrix4f();
    private static boolean cOk;
    private static final Vector3f CC = new Vector3f();
    private static final Vector3f CU = new Vector3f();
    private static final Vector3f CV = new Vector3f();
    private static float cDepth;

    // This frame's reticle (hand event -> draw).
    private static boolean pending;
    private static float halfTan;
    private static boolean etched;
    private static final Vector3f P = new Vector3f();
    private static float halfWidth;
    private static float alpha;
    private static int rgb;
    private static ResourceLocation texture;

    /** Harness: last drawn reticle centre (sight-axis vanishing point), window px {@code {x, y, drawn, inWindow}}. */
    public static final float[] CENTRE_PX = new float[4];
    /** Harness: last drawn sight axis, world {@code {x, y, z}} (camera rotation; bob / shake in view space ignored). */
    public static final float[] AXIS_WORLD = new float[3];

    private static boolean timing;
    private static int[] queries;
    private static final boolean[] PENDING = new boolean[FRAMES];
    private static int frame;
    private static long handNanos;
    private static long drawNanos;
    private static long gpuNanos;
    private static int cpuSamples;
    private static int gpuSamples;

    private Reticle() {
    }

    public static void onFrame(RenderFrameEvent.Pre e) {
        pending = false;
        CENTRE_PX[2] = 0;
    }

    /**
     * Hand pass after the mounts: active mounted non-PiP sight with a reticle => window + axis in view space. {@code m}:
     * gun model -> pose stack (drawn); {@code aims}: this frame's mount frames, {@code ref}: on the reference pose;
     * {@code ads}: eased; {@code fovDeg}: this frame's world (= hand) FOV.
     */
    static void hand(GunDef def, GunState s, GunRig rig, Matrix4f m, MountRender.Aims aims, MountRender.Aims ref,
                     float ads, float fovDeg, float now) {
        long t0 = System.nanoTime();
        List<Sights.Sight> list = SightControl.list(def, s);
        int at = Math.min(Math.max(SightControl.active(), 0), list.size() - 1);
        Sights.Sight active = list.get(at);
        int k = active.path() == null || active.weapon() ? -1 : at - (list.getFirst().path() == null ? 1 : 0);
        if (active.pip() || k < 0 || k >= aims.count || k >= ref.count || aims.models[k] == null) {
            return;
        }
        AttachmentDef attachment = Tree.mount(s.attachments(), active.path()).def();
        AttachmentDef.Sight sight = attachment.sight(active.channel());
        alpha = ReticleMath.fade(ads);
        if (sight.reticle() == null || alpha <= 0) {
            return;
        }
        GemRenderGltfModel model = aims.models[k];
        Matrix4f[] rest = MountRender.rest(model);
        // F (full-ADS view) -> view now: G = MV m D F^-1, D = mount frame drawn x reference^-1 (sight's own motion).
        ViewmodelRenderer.aligned(def, s, rig, list, at, VMF);
        D.set(aims.frames[k]).mul(FL.set(ref.frames[k]).invertAffine());
        G.set(RenderSystem.getModelViewMatrix()).mul(m).mul(D).mul(FL.set(VMF).invertAffine());
        if (model != cModel || sight != cSight || !VMF.equals(C_VMF) || !ref.frames[k].equals(C_REF)) {
            cModel = model;
            cSight = sight;
            C_VMF.set(VMF);
            C_REF.set(ref.frames[k]);
            cOk = window(attachment.lensNode(sight), model, rest, ref.frames[k]);
            CC.set(C);
            CU.set(U);
            CV.set(V);
            cDepth = -CC.z;
        }
        if (!cOk) {
            return;
        }
        G.transformPosition(C.set(CC));
        G.transformDirection(U.set(CU));
        G.transformDirection(V.set(CV));
        float unit = G.transformDirection(A.set(0, 0, -1)).length();
        A.normalize();
        G.transformDirection(X.set(1, 0, 0)).normalize();
        G.transformDirection(Y.set(0, 1, 0)).normalize();
        LocalGun.sightFlex(active, now, FLEX);
        A.fma((float) Math.tan(Math.toRadians(FLEX[0])), X)
                .fma((float) Math.tan(Math.toRadians(FLEX[1])), Y).normalize();
        if (!(C.dot(A) > 1e-4F)) {
            return;
        }
        halfTan = ReticleMath.halfTan(sight.reticleSize(), fovDeg);
        etched = !sight.collimated();
        if (etched) {
            // Image centre = axis x window plane in F, carried with the optic; flex shifts the optic.
            G.transformPosition(P.set(0, 0, -cDepth));
            P.fma((float) Math.tan(Math.toRadians(FLEX[0])) * C.dot(A), X)
                    .fma((float) Math.tan(Math.toRadians(FLEX[1])) * C.dot(A), Y);
            halfWidth = halfTan * cDepth * unit;
        }
        label = RangeReadout.label(s, active);
        if (label != null && !placeLabel()) {
            label = null;
        }
        rgb = sight.reticleColor();
        texture = sight.reticle();
        pending = true;
        var win = Minecraft.getInstance().getWindow();
        ViewObservers.get().reticleImage(ReticleMath.imagePx(halfTan, fovDeg, win.getHeight()));
        Matrix4f proj = RenderSystem.getProjectionMatrix();
        Vector3f centre = etched ? P : A;
        CENTRE_PX[0] = (1 + proj.m00() * centre.x / -centre.z) / 2 * win.getWidth();
        CENTRE_PX[1] = (1 - proj.m11() * centre.y / -centre.z) / 2 * win.getHeight();
        CENTRE_PX[2] = centre.z < 0 ? 1 : 0;
        CENTRE_PX[3] = (etched ? inWindow(P) : ReticleMath.centreInWindow(C, U, V, A, Q)) ? 1 : 0;
        Minecraft.getInstance().gameRenderer.getMainCamera().rotation().transform(Q.set(A));
        AXIS_WORLD[0] = Q.x;
        AXIS_WORLD[1] = Q.y;
        AXIS_WORLD[2] = Q.z;
        handNanos += System.nanoTime() - t0;
    }

    /** {@code p}, on the window plane, inside the window ellipse. */
    private static boolean inWindow(Vector3f p) {
        HI.set(p).sub(C);
        float a = HI.dot(U) / U.lengthSquared(), b = HI.dot(V) / V.lengthSquared();
        return a * a + b * b <= 1;
    }

    /** Image coordinates of window-plane point {@code q}: etched => linear in the plane about {@link #P}. */
    private static void uv(Vector3f q, float[] out) {
        if (!etched) {
            ReticleMath.uv(q, A, X, Y, halfTan, out);
            return;
        }
        HI.set(q).sub(P);
        out[0] = 0.5F + HI.dot(X) / (2 * halfWidth);
        out[1] = 0.5F - HI.dot(Y) / (2 * halfWidth);
    }

    /**
     * Readout plane on the window (view space), x = {@code X}; false => centre outside the window.
     */
    private static boolean placeLabel() {
        float along = C.dot(A);
        float rho = (float) Math.sqrt(Math.min(U.lengthSquared(), V.lengthSquared())) / along;
        Q.set(A).fma(LABEL_X * rho, X).fma(-LABEL_Y * rho, Y);
        U.cross(V, LO);
        float t = C.dot(LO) / Q.dot(LO);
        if (!(t > 0)) {
            return false;
        }
        Q.mul(t);
        HI.set(Q).sub(C);
        float a = HI.dot(U) / U.lengthSquared(), b = HI.dot(V) / V.lengthSquared();
        if (a * a + b * b > 1) {
            return false;
        }
        X.cross(Y, HI);
        LABEL_POSE.set(X.x, X.y, X.z, 0, Y.x, Y.y, Y.z, 0, HI.x, HI.y, HI.z, 0, Q.x, Q.y, Q.z, 1);
        labelH = t * LABEL_H * rho;
        return true;
    }

    /**
     * Window in F (eye at origin, sight axis -Z): centre {@link #C}, semi-axes {@link #U} / {@link #V} (normal to the
     * axis). Lens node: its bounds, the two box axes widest across the axis, at its near face. Else circle about the axis
     * inscribed in the sight's bounds, at their far (front) end. False => none.
     */
    private static boolean window(@Nullable String lensNode, GemRenderGltfModel model, Matrix4f[] rest,
                                  Matrix4f frame) {
        SkinnedBounds b = model.bounds();
        int lens = lensNode == null ? -1 : model.layout().nodeTable().slotOfName(lensNode);
        if (lens >= 0) {
            for (int i = 0; i < b.size(); i++) {
                if (b.slot(i) != lens) {
                    continue;
                }
                b.box(i, BOX);
                FL.set(VMF).mul(frame).mul(rest[lens]);
                FL.transformPosition((BOX[0] + BOX[3]) / 2, (BOX[1] + BOX[4]) / 2, (BOX[2] + BOX[5]) / 2, C);
                float depth = 0;
                for (int j = 0; j < 3; j++) {
                    float h = (BOX[j + 3] - BOX[j]) / 2;
                    FL.transformDirection(j == 0 ? h : 0, j == 1 ? h : 0, j == 2 ? h : 0, H[j]);
                    depth += Math.abs(H[j].z);
                    H[j].z = 0;
                }
                // Widest two across the axis = the lens disc.
                int thin = 0;
                for (int j = 1; j < 3; j++) {
                    if (H[j].lengthSquared() < H[thin].lengthSquared()) {
                        thin = j;
                    }
                }
                U.set(H[(thin + 1) % 3]);
                V.set(H[(thin + 2) % 3]);
                C.z = (C.z + depth) * PULL;
                return C.z < 0 && U.lengthSquared() > 0 && V.lengthSquared() > 0;
            }
            return false;
        }
        LO.set(Float.POSITIVE_INFINITY);
        HI.set(Float.NEGATIVE_INFINITY);
        for (int i = 0; i < b.size(); i++) {
            b.box(i, BOX);
            FL.set(VMF).mul(frame).mul(rest[b.slot(i)]);
            for (int c = 0; c < 8; c++) {
                FL.transformPosition(BOX[(c & 1) != 0 ? 3 : 0], BOX[(c & 2) != 0 ? 4 : 1], BOX[(c & 4) != 0 ? 5 : 2],
                        Q);
                LO.min(Q);
                HI.max(Q);
            }
        }
        float r = ReticleMath.inscribed(LO, HI);
        if (!(r > 0) || !(LO.z < 0)) {
            return false;
        }
        C.set(0, 0, LO.z * PULL);
        U.set(r, 0, 0);
        V.set(0, r, 0);
        return true;
    }

    /** As {@link #draw}: rangefinder screen digits. */
    public static void drawScreen() {
        if (!RangeReadout.hasScreen()) {
            return;
        }
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        RangeReadout.drawScreen();
        mv.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    /** After {@code renderHandsWithItems} (GemRender HAND flushed): window disc, reticle mapped, hand projection. */
    public static void draw() {
        if (!pending) {
            return;
        }
        pending = false;
        int id = ReticleTextures.id(texture);
        if (id == 0) {
            return;
        }
        int slot = timing ? beginGpu() : -1;
        long t0 = System.nanoTime();
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, id);
        int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, bl = rgb & 0xFF, a = Math.round(alpha * 255);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN,
                DefaultVertexFormat.POSITION_TEX_COLOR);
        uv(C, UV);
        b.addVertex(C.x, C.y, C.z).setUv(UV[0], UV[1]).setColor(r, g, bl, a);
        for (int i = 0; i <= SEGMENTS; i++) {
            double t = 2 * Math.PI * i / SEGMENTS;
            float c = (float) Math.cos(t), s = (float) Math.sin(t);
            Q.set(C).fma(c, U).fma(s, V);
            uv(Q, UV);
            b.addVertex(Q.x, Q.y, Q.z).setUv(UV[0], UV[1]).setColor(r, g, bl, a);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        if (label != null) {
            int c = rgb == AttachmentDef.Sight.WHITE ? PipScope.LABEL_ARGB & 0xFFFFFF : rgb;
            RangeReadout.draw(label, LABEL_POSE, 0, 0, labelH, a << 24 | c, false);
        }
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        mv.popMatrix();
        RenderSystem.applyModelViewMatrix();
        drawNanos += System.nanoTime() - t0;
        cpuSamples++;
        if (slot >= 0) {
            GL33.glQueryCounter(queries[slot * 2 + 1], GL33.GL_TIMESTAMP);
            PENDING[slot] = true;
        }
    }

    private static int beginGpu() {
        if (queries == null) {
            queries = new int[FRAMES * 2];
            GL15.glGenQueries(queries);
        }
        for (int i = 0; i < FRAMES; i++) {
            if (PENDING[i] && GL15.glGetQueryObjecti(queries[i * 2 + 1], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
                gpuNanos += GL33.glGetQueryObjecti64(queries[i * 2 + 1], GL15.GL_QUERY_RESULT)
                        - GL33.glGetQueryObjecti64(queries[i * 2], GL15.GL_QUERY_RESULT);
                gpuSamples++;
                PENDING[i] = false;
            }
        }
        int slot = frame++ % FRAMES;
        if (PENDING[slot]) {
            return -1;
        }
        GL33.glQueryCounter(queries[slot * 2], GL33.GL_TIMESTAMP);
        return slot;
    }

    /**
     * Harness: {@code hand + draw CPU us/frame (GPU queries out), gpu us/frame, samples} since the last call; resets;
     * first call starts GPU timestamps.
     */
    public static String stats() {
        timing = true;
        String out = String.format(Locale.ROOT, "hand %.2f us draw %.2f us (n=%d) gpu %.2f us (n=%d)",
                cpuSamples == 0 ? 0.0 : handNanos / 1e3 / cpuSamples, cpuSamples == 0 ? 0.0 : drawNanos / 1e3 / cpuSamples,
                cpuSamples, gpuSamples == 0 ? 0.0 : gpuNanos / 1e3 / gpuSamples, gpuSamples);
        handNanos = drawNanos = gpuNanos = 0;
        cpuSamples = gpuSamples = 0;
        return out;
    }
}
