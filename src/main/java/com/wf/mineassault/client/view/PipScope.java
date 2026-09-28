package com.wf.mineassault.client.view;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.norwood.ahf.stance.AhfStance;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.gemrender.gltf.skin.SkinnedBounds;
import com.wf.mineassault.client.ClientConfig;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.item.AttachmentItem;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import com.wf.mineassault.pack.def.Transform;
import com.wf.wflib.client.cam.OffscreenView;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Picture-in-picture sight: {@code sight.pip} + {@code lensNode} => the level from the eye along the gun's aim
 * ({@link OffscreenView} shared grid) at {@code RenderFrameEvent.Pre} into a square target, reticle + scope shadow
 * composed into it, drawn as a disc in the lens plane in the hand pass. Lens geometry = last hand frame's. Scope frame
 * F = view space at full ADS without sway: eye = exit pupil, picture axes = F x/y. Render thread.
 */
public final class PipScope {
    private static final int SEGMENTS = 48;
    /** Below this ADS progress no pass runs (lens far off the eye => black anyway). */
    private static final float MIN_ADS = 0.02F;
    /** Disc pulled toward the eye: the ocular mesh at the same depth would z-fight. */
    private static final float PULL = 0.98F;
    /** Shadow edge width, lens radii. */
    private static final float SOFT = 0.08F;
    /** Magnification approach rate between zoom levels, 1/s. */
    private static final float LEVEL_RATE = 10F;
    /** GPU timestamp pairs in flight; read when available. */
    private static final int FRAMES = 4;
    /** No pass this long => view + target freed. */
    private static final long IDLE_NANOS = 2_000_000_000L;

    @Nullable
    private static OffscreenView view;
    @Nullable
    private static TextureTarget target;
    private static final float[] OFF = new float[2];

    // Last hand frame.
    private static boolean lensValid;
    private static float lensTan;
    private static float handFov = 70;
    /** Shadow hole {@code {x, y, radius}}, lens radii (harness). */
    public static final float[] HOLE = new float[3];
    /** Last lens on screen, window px {@code {x, y, radius}} (harness). */
    public static final float[] LENS_PX = new float[3];
    /** Pass drawn this frame => disc drawn by the hand pass. */
    private static boolean rendered;

    @Nullable
    private static AttachmentDef sight;
    private static int level;
    private static float magnification = 1;
    private static long lastNanos;
    private static long lastPass;

    private static final Map<GemRenderGltfModel, Matrix4f[]> REST = new IdentityHashMap<>();
    private static final Matrix4f FL = new Matrix4f();
    private static final Matrix4f G = new Matrix4f();
    private static final Matrix4f SLOT = new Matrix4f();
    private static final Matrix4f VMF = new Matrix4f();
    private static final Matrix4f ORTHO = new Matrix4f().setOrtho(-1, 1, -1, 1, -1, 1);
    private static final Vector3f C = new Vector3f();
    private static final Vector3f V = new Vector3f();
    private static final Vector3f A = new Vector3f();
    private static final Vector3f X = new Vector3f();
    private static final Vector3f Y = new Vector3f();
    private static final Vector3f P = new Vector3f();
    private static final float[] BOX = new float[6];

    /** GPU timestamps only after the first {@link #stats()} call. */
    private static boolean timing;
    private static int[] queries;
    private static final boolean[] PENDING = new boolean[FRAMES];
    private static int frame;
    private static long cpuNanos;
    private static long gpuNanos;
    private static int cpuSamples;
    private static int gpuSamples;

    private PipScope() {
    }

    /** Fitted sight when PiP, else null. */
    @Nullable
    public static AttachmentDef pipSight(GunState s) {
        Holder<Item> h = s.attachments().get(Slot.SIGHT);
        return h != null && h.value() instanceof AttachmentItem ai && ai.def().sight() != null
                && ScopeMath.pip(ai.def().sight()) ? ai.def() : null;
    }

    /** Scope picture drawn this frame. */
    public static boolean shown() {
        return rendered;
    }

    public static float magnification() {
        return magnification;
    }

    public static int level() {
        return level;
    }

    /** Next / previous zoom level of the shown PiP sight. */
    public static void cycle(int dir) {
        if (rendered) {
            level = ScopeMath.step(level, sight.sight().zoom().size(), dir);
        }
    }

    /** Wheel while aiming through a multi-level PiP sight: zoom level instead of hotbar. */
    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (rendered && sight.sight().zoom().size() > 1 && LocalGun.ads(0) > 0.5F && e.getScrollDeltaY() != 0) {
            cycle(e.getScrollDeltaY() > 0 ? 1 : -1);
            e.setCanceled(true);
        }
    }

    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        close();
    }

    /** Scope pass for this frame, from last frame's lens; after {@code LocalGun.onFrame} (recoil). */
    public static void onFrame(RenderFrameEvent.Pre e) {
        rendered = false;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        float camPt = e.getPartialTick().getGameTimeDeltaPartialTick(true);
        if (sight == null) {
            close();
            return;
        }
        long now = System.nanoTime();
        if (p == null || mc.level == null || !lensValid || !mc.options.getCameraType().isFirstPerson()
                || LocalGun.ads(pt) < MIN_ADS) {
            if (now - lastPass > IDLE_NANOS) {
                close();
            }
            return;
        }
        lastPass = now;
        int size = ClientConfig.SCOPE_RESOLUTION.get();
        if (target == null || target.width != size) {
            if (target != null) {
                target.destroyBuffers();
            }
            target = new TextureTarget(size, size, true, Minecraft.ON_OSX);
            // Boxy PRECISE distant-entity depth asks the pass's "main" target for a stencil.
            target.enableStencil();
            target.setClearColor(0, 0, 0, 1);
        }
        if (view == null) {
            view = OffscreenView.sharedGrid();
        }
        int slot = -1;
        if (timing) {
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
            slot = frame++ % FRAMES;
            if (PENDING[slot]) {
                slot = -1;
            } else {
                GL33.glQueryCounter(queries[slot * 2], GL33.GL_TIMESTAMP);
            }
        }

        float fov = ScopeMath.fovDeg(lensTan, handFov, mc.options.fov().get(), magnification);
        // Same call GameRenderer makes this frame (idempotent); a fresh Camera never ticks => eye height 0.
        Camera cam = mc.gameRenderer.getMainCamera();
        cam.setup(mc.level, mc.getCameraEntity() != null ? mc.getCameraEntity() : p, false, false, camPt);
        LocalGun.offset(mc, pt, OFF);
        Vec3 pos = cam.getPosition();
        rendered = view.render(p, pos, cam.getYRot() + OFF[0], cam.getXRot() + OFF[1],
                AhfStance.cameraRoll(p, camPt), fov, target, e.getPartialTick());
        if (rendered) {
            compose(mc);
        }

        if (slot >= 0) {
            GL33.glQueryCounter(queries[slot * 2 + 1], GL33.GL_TIMESTAMP);
            PENDING[slot] = rendered;
        }
        if (rendered) {
            cpuNanos += System.nanoTime() - now;
            cpuSamples++;
        }
    }

    /** Reticle, then shadow, over the level picture; main target bound after. */
    private static void compose(Minecraft mc) {
        TextureTarget t = target;
        t.bindWrite(true);
        Matrix4f savedProjection = RenderSystem.getProjectionMatrix();
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(ORTHO, VertexSorting.ORTHOGRAPHIC_Z);
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        // Level passes leave alpha 0 on terrain; the disc shader discards alpha 0.
        RenderSystem.colorMask(false, false, false, true);
        RenderSystem.clearColor(0, 0, 0, 1);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            AttachmentDef.Sight s = sight.sight();
            if (s.reticle() != null) {
                RenderSystem.setShader(GameRenderer::getPositionTexShader);
                RenderSystem.setShaderTexture(0, s.reticle());
                BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
                b.addVertex(-1, -1, 0).setUv(0, 1);
                b.addVertex(1, -1, 0).setUv(1, 1);
                b.addVertex(1, 1, 0).setUv(1, 0);
                b.addVertex(-1, 1, 0).setUv(0, 0);
                BufferUploader.drawWithShader(b.buildOrThrow());
            } else {
                duplex();
            }
            shadow(HOLE[0], HOLE[1], HOLE[2]);
        } finally {
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection, savedSorting);
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    /** Default reticle: fine cross, heavy posts from 0.35 to the rim. */
    private static void duplex() {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float fine = 0.004F;
        float post = 0.03F;
        rect(b, -1, -fine, 1, fine);
        rect(b, -fine, -1, fine, 1);
        rect(b, 0.35F, -post, 1, post);
        rect(b, -1, -post, -0.35F, post);
        rect(b, -post, -1, post, -0.35F);
        rect(b, -post, 0.35F, post, 1);
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    private static void rect(BufferBuilder b, float x0, float y0, float x1, float y1) {
        b.addVertex(x0, y0, 0).setColor(0, 0, 0, 255);
        b.addVertex(x1, y0, 0).setColor(0, 0, 0, 255);
        b.addVertex(x1, y1, 0).setColor(0, 0, 0, 255);
        b.addVertex(x0, y1, 0).setColor(0, 0, 0, 255);
    }

    /** Black outside the hole: soft ring {@code R -> R + SOFT}, then solid to beyond the corners. */
    private static void shadow(float cx, float cy, float r) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_STRIP,
                DefaultVertexFormat.POSITION_COLOR);
        float inner = Math.max(r, 0);
        float outer = inner + SOFT;
        float far = 4 + Math.abs(cx) + Math.abs(cy);
        for (int i = 0; i <= SEGMENTS; i++) {
            double t = 2 * Math.PI * i / SEGMENTS;
            float c = (float) Math.cos(t);
            float s = (float) Math.sin(t);
            b.addVertex(cx + c * inner, cy + s * inner, 0).setColor(0, 0, 0, r > 0 ? 0 : 255);
            b.addVertex(cx + c * outer, cy + s * outer, 0).setColor(0, 0, 0, 255);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_STRIP, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i <= SEGMENTS; i++) {
            double t = 2 * Math.PI * i / SEGMENTS;
            float c = (float) Math.cos(t);
            float s = (float) Math.sin(t);
            b.addVertex(cx + c * outer, cy + s * outer, 0).setColor(0, 0, 0, 255);
            b.addVertex(cx + c * far, cy + s * far, 0).setColor(0, 0, 0, 255);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    /**
     * Hand pass, after the gun: lens of the fitted PiP sight from {@code m} (gun model -> pose space) and draws last
     * pass's picture on it. {@code hFov}: this frame's hand FOV.
     */
    static void hand(GunDef def, GunState s, GunRig rig, Matrix4f m, float hFov, @Nullable GunDef.Placement placement) {
        AttachmentDef a = pipSight(s);
        if (a != sight) {
            sight = a;
            level = 0;
            magnification = a == null ? 1 : a.sight().zoom().getFirst();
        }
        lensValid = false;
        handFov = hFov;
        if (a == null) {
            return;
        }
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min((now - lastNanos) / 1e9F, 0.1F);
        lastNanos = now;
        float want = a.sight().zoom().get(Math.min(level, a.sight().zoom().size() - 1));
        magnification += (want - magnification) * Math.min(1, dt * LEVEL_RATE);

        GemRenderGltfModel model = a.display().model() == null ? null : GunModels.model(a.display().model());
        if (model == null) {
            return;
        }
        int lens = model.layout().nodeTable().slotOfName(a.sight().lensNode());
        if (lens < 0 || !box(model.bounds(), lens)) {
            return;
        }
        // F: viewmodel at ADS 1, aim node on the axis; F -> view now: G = MV x m x F^-1 (pose stack = MV^-1).
        ViewmodelMath.viewmodel(def.viewmodel(), 1, 0, placement == null ? null : placement.aimOffset(),
                placement == null ? null : placement.aimRotate(), VMF);
        if (rig.aim >= 0) {
            VMF.transformPosition(rig.palette[rig.aim].getTranslation(V));
            VMF.translateLocal(-V.x, -V.y, 0);
        }
        FL.set(VMF).mul(frame(def, rig, placement, SLOT)).mul(rest(model)[lens]);
        G.set(RenderSystem.getModelViewMatrix()).mul(m).mul(VMF.invertAffine());
        float bx = (BOX[0] + BOX[3]) / 2, by = (BOX[1] + BOX[4]) / 2, bz = (BOX[2] + BOX[5]) / 2;
        FL.transformPosition(bx, by, bz, C);
        if (C.z > -1e-4F) {
            return;
        }
        // Lens radius = largest box half-axis across the F view axis.
        float r = 0;
        for (int i = 0; i < 3; i++) {
            float h = (BOX[i + 3] - BOX[i]) / 2;
            FL.transformDirection(i == 0 ? h : 0, i == 1 ? h : 0, i == 2 ? h : 0, V);
            r = Math.max(r, (float) Math.sqrt(V.x * V.x + V.y * V.y));
        }
        float dF = -C.z;
        lensTan = r / dF;
        Float er = a.sight().eyeRelief();
        float relief = er != null ? er : dF;
        G.transformPosition(P.set(0, 0, relief - dF));
        G.transformPosition(C);
        float scale = G.transformDirection(X.set(1, 0, 0)).length();
        X.div(scale);
        G.transformDirection(Y.set(0, 1, 0)).normalize();
        G.transformDirection(A.set(0, 0, -1)).normalize();
        r *= scale;
        if (C.z > -1e-4F) {
            return;
        }
        lensValid = true;
        Matrix4f proj = RenderSystem.getProjectionMatrix();
        var win = Minecraft.getInstance().getWindow();
        LENS_PX[0] = (1 + proj.m00() * C.x / -C.z) / 2 * win.getWidth();
        LENS_PX[1] = (1 - proj.m11() * C.y / -C.z) / 2 * win.getHeight();
        LENS_PX[2] = r / -C.z * proj.m11() / 2 * win.getHeight();
        ScopeMath.shadow(P, A, X, Y, r, relief * scale, HOLE);

        if (!rendered || target == null) {
            return;
        }
        disc(r);
    }

    /** Slot frame in gun model space: parent node x slot transform x placement transform (MW order). */
    private static Matrix4f frame(GunDef def, GunRig rig, @Nullable GunDef.Placement placement, Matrix4f out) {
        GunDef.SlotDef sd = def.slots().get(Slot.SIGHT);
        String node = placement != null && placement.node() != null ? placement.node() : sd.node();
        int n = node == null ? -1 : rig.table.slotOfName(node);
        out.identity();
        if (n >= 0) {
            out.mul(rig.palette[n]);
        }
        mw(out, sd.transform());
        if (placement != null) {
            mw(out, placement.transform());
        }
        return out;
    }

    /** MW {@code applyTransform}: {@code T S Ry Rx Rz}. */
    private static void mw(Matrix4f m, Transform t) {
        m.translate(t.translate().x(), t.translate().y(), t.translate().z())
                .scale(t.scale().x(), t.scale().y(), t.scale().z())
                .rotateY(ViewmodelMath.rad(t.rotate().y()))
                .rotateX(ViewmodelMath.rad(t.rotate().x()))
                .rotateZ(ViewmodelMath.rad(t.rotate().z()));
    }

    private static boolean box(SkinnedBounds bounds, int slot) {
        for (int i = 0; i < bounds.size(); i++) {
            if (bounds.slot(i) == slot) {
                bounds.box(i, BOX);
                return true;
            }
        }
        return false;
    }

    /** Bounded: a resource reload replaces every model. */
    private static Matrix4f[] rest(GemRenderGltfModel model) {
        Matrix4f[] r = REST.get(model);
        if (r == null) {
            if (REST.size() > 64) {
                REST.clear();
            }
            r = model.restPalette();
            REST.put(model, r);
        }
        return r;
    }

    /** Scope picture on the lens-plane disc (centre {@link #C}, axes {@link #X} / {@link #Y}), view space. */
    private static void disc(float r) {
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION_TEX);
        b.addVertex(C.x * PULL, C.y * PULL, C.z * PULL).setUv(0.5F, 0.5F);
        for (int i = 0; i <= SEGMENTS; i++) {
            double t = 2 * Math.PI * i / SEGMENTS;
            float c = (float) Math.cos(t) * r;
            float s = (float) Math.sin(t) * r;
            // Colour attachment origin bottom-left = picture +y up.
            b.addVertex((C.x + c * X.x + s * Y.x) * PULL, (C.y + c * X.y + s * Y.y) * PULL,
                    (C.z + c * X.z + s * Y.z) * PULL).setUv(0.5F + 0.5F * c / r, 0.5F + 0.5F * s / r);
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
        mv.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    /** {@code cpu ms/frame, gpu ms/frame, samples} since the last call; resets; first call starts GPU timing. */
    public static String stats() {
        timing = true;
        String out = String.format(Locale.ROOT, "cpu %.3f ms (n=%d) gpu %.3f ms (n=%d)",
                cpuSamples == 0 ? 0.0 : cpuNanos / 1e6 / cpuSamples, cpuSamples,
                gpuSamples == 0 ? 0.0 : gpuNanos / 1e6 / gpuSamples, gpuSamples);
        cpuNanos = gpuNanos = 0;
        cpuSamples = gpuSamples = 0;
        return out;
    }

    private static void close() {
        if (view != null) {
            view.close();
            view = null;
        }
        if (target != null) {
            target.destroyBuffers();
            target = null;
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
        if (queries != null) {
            GL15.glDeleteQueries(queries);
            queries = null;
            Arrays.fill(PENDING, false);
        }
        lensValid = false;
    }
}
