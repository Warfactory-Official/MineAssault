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
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.client.LocalGun;
import com.wf.mineassault.client.SightControl;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.client.cam.OffscreenView;
import com.wf.wflib.client.cam.SightSensor;
import com.wf.wflib.drone.cam.CameraMode;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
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
import java.util.List;
import java.util.Locale;

/**
 * Picture-in-picture sight: {@code sight.pip} + {@code lensNode} => the level from the eye along the gun's aim
 * ({@link OffscreenView} shared grid) at {@code RenderFrameEvent.Pre} into a square target, reticle + scope shadow
 * composed into it, drawn on the lens mesh's own triangles in the hand pass (each vertex projected along its eye ray
 * onto the picture plane; world depth-tested => rings / hoods in front clip it). Rangefinder readout composed with
 * the reticle drift. Lens geometry = last hand frame's. Scope frame
 * F = view space at full ADS without sway: eye = exit pupil, picture axes = F x/y. Render thread.
 */
public final class PipScope {
    private static final int SEGMENTS = 48;
    /** Below this ADS progress no pass runs (lens far off the eye => black anyway). */
    private static final float MIN_ADS = 0.02F;
    /** Polygon offset (factor, units) over the coplanar ocular mesh; layers share it (equal depth, LEQUAL). */
    private static final float OFFSET_FACTOR = -1, OFFSET_UNITS = -8;
    private static final ResourceLocation DUPLEX = ResourceLocation.fromNamespaceAndPath("mineassault", "pip_duplex");
    private static final int DUPLEX_PX = 512;
    private static boolean duplexReady;
    /** Lens triangles in attachment model space (rest pose), per model + lens slot. */
    private static final java.util.Map<GemRenderGltfModel, java.util.Map<Integer, float[]>> LENS_TRIS =
            new java.util.IdentityHashMap<>();
    /** This frame: lens model -> view, its triangles. */
    private static final Matrix4f LENS_VIEW = new Matrix4f();
    @Nullable
    private static float[] lensTris;
    private static final Vector3f LV = new Vector3f();
    /** Rangefinder readout centre (right of the lower post), glyph line height; lens radii from the reticle centre. */
    private static final float LABEL_X = 0.3F, LABEL_Y = 0.42F, LABEL_H = 0.12F;
    static final int LABEL_ARGB = 0xFFFF3B30;
    @Nullable
    private static String label;
    private static final Matrix4f IDENTITY = new Matrix4f();
    /** Shadow edge width, lens radii. */
    private static final float SOFT = 0.08F;
    /** Magnification approach rate between zoom levels, 1/s. */
    private static final float LEVEL_RATE = 10F;
    /** Picture FOV above, degrees => no pass (lens at the eye). */
    static final float MAX_FOV = 150F;
    /** GPU timestamp pairs in flight; read when available. */
    private static final int FRAMES = 4;
    /** No pass this long => view + target freed. */
    private static final long IDLE_NANOS = 2_000_000_000L;

    @Nullable
    private static SightSensor view;
    /** Mode of the shown sight's mount ({@code Mount.sensor}); null => plain. */
    @Nullable
    private static CameraMode sensor;
    @Nullable
    private static TextureTarget target;
    private static final float[] OFF = new float[2];
    private static final float[] SHAKE = new float[3];
    private static final float[] FLEX = new float[2];
    private static float driftX, driftY;
    /** Share of the rendered picture the lens shows ({@link ScopeMath#crop}); harness. */
    static float crop = 1;

    // Last hand frame.
    private static boolean lensValid;
    private static float lensTan;
    /** tan of the last picture's half FOV. */
    private static float pictureTan = 1;
    private static float handFov = 70;
    /** Shadow hole {@code {x, y, radius}}, lens radii (harness). */
    public static final float[] HOLE = new float[3];
    /** Last lens on screen, window px {@code {x, y, radius}} (harness). */
    public static final float[] LENS_PX = new float[3];
    /** Pass drawn this frame => disc drawn by the hand pass. */
    private static boolean rendered;

    @Nullable
    private static AttachmentDef sight;
    @Nullable
    private static AttachmentDef.Sight selectedSight;
    private static int level;
    /** Magnification approached; listed level ({@link #cycle}) or Ctrl + wheel within the listed range. */
    private static float wanted = 1;
    private static float magnification = 1;
    private static long lastNanos;
    private static long lastPass;

    private static final Matrix4f FL = new Matrix4f();
    private static final Matrix4f G = new Matrix4f();
    private static final Matrix4f VMF = new Matrix4f();
    private static final Matrix4f ORTHO = new Matrix4f();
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
        if (rendered && selectedSight != null) {
            level = ScopeMath.step(level, selectedSight.zoom().size(), dir);
            wanted = selectedSight.zoom().get(level);
        }
    }

    /** Ctrl + wheel while aiming through a multi-level PiP sight: {@link ScopeMath#ZOOM_STEP} per notch, not hotbar. */
    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (rendered && selectedSight != null && selectedSight.zoom().size() > 1 && Screen.hasControlDown()
                && LocalGun.ads(0) > 0.5F && e.getScrollDeltaY() != 0) {
            wanted = ScopeMath.adjust(wanted, selectedSight.zoom(), e.getScrollDeltaY());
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
            view = new SightSensor(OffscreenView.sharedGrid());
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

        float fov = ScopeMath.fovDeg(lensTan, handFov, mc.options.fov().get() / LocalGun.refZoom(), magnification);
        if (!(fov < MAX_FOV)) {
            return;
        }
        pictureTan = (float) Math.tan(Math.toRadians(fov) / 2);
        float pass = ScopeMath.passFovDeg(fov, mc.gameRenderer.getDepthFar());
        crop = ScopeMath.crop(fov, pass);
        // Same call GameRenderer makes this frame (idempotent); a fresh Camera never ticks => eye height 0.
        Camera cam = mc.gameRenderer.getMainCamera();
        cam.setup(mc.level, mc.getCameraEntity() != null ? mc.getCameraEntity() : p, false, false, camPt);
        LocalGun.offset(mc, pt, OFF);
        // ComputeCameraAngles (shake) runs after this pass.
        if (!ViewmodelRenderer.shake(SHAKE)) {
            SHAKE[0] = SHAKE[1] = SHAKE[2] = 0;
        }
        Vec3 pos = cam.getPosition();
        rendered = view.render(p, pos, cam.getYRot() + OFF[0] - SHAKE[0], cam.getXRot() + OFF[1] - SHAKE[1],
                AhfStance.cameraRoll(p, camPt) - SHAKE[2], pass, target, e.getPartialTick(), sensor);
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

    /** Shadow over the lens part ({@link #crop}) of the level picture; main target bound after. */
    private static void compose(Minecraft mc) {
        TextureTarget t = target;
        t.bindWrite(true);
        Matrix4f savedProjection = RenderSystem.getProjectionMatrix();
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(ORTHO.setOrtho(-1 / crop, 1 / crop, -1 / crop, 1 / crop, -1, 1),
                VertexSorting.ORTHOGRAPHIC_Z);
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
            shadow(HOLE[0], HOLE[1], HOLE[2]);
            if (label != null) {
                com.wf.mineassault.client.RangeReadout.draw(label, IDENTITY, driftX + LABEL_X, driftY - LABEL_Y, LABEL_H,
                        LABEL_ARGB, true);
            }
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
     * Hand pass, after the gun and its mounts: lens of the active sight when PiP, from {@code m} (gun model -> pose
     * space) and {@code aims} (this frame's mount frames), and draws last pass's picture on it. {@code hFov}: this
     * frame's hand FOV.
     */
    static void hand(GunDef def, GunState s, GunRig rig, Matrix4f m, float hFov, float time,
                     MountRender.Aims aims) {
        List<Sights.Sight> list = SightControl.list(def, s);
        int at = Math.min(Math.max(SightControl.active(), 0), list.size() - 1);
        Sights.Sight active = list.get(at);
        int k = active.path() == null || active.weapon() ? -1 : at - (list.getFirst().path() == null ? 1 : 0);
        AttachmentDef a = active.pip() && k >= 0 && k < aims.count
                ? Tree.mount(s.attachments(), active.path()).def() : null;
        AttachmentDef.Sight mode = a == null ? null : a.sight(active.channel());
        Mount mount = a == null ? null : Tree.mount(s.attachments(), active.path());
        // Saved index past a pack's shortened list => plain.
        sensor = mount == null || mount.sensor() == 0 || mount.sensor() > a.sensors().size() ? null
                : a.sensors().get(mount.sensor() - 1).mode();
        if (a != sight || mode != selectedSight) {
            sight = a;
            selectedSight = mode;
            level = 0;
            magnification = wanted = mode == null ? 1 : mode.zoom().getFirst();
        }
        lensValid = false;
        handFov = hFov;
        if (a == null) {
            label = null;
            return;
        }
        label = com.wf.mineassault.client.RangeReadout.label(s, active);
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min((now - lastNanos) / 1e9F, 0.1F);
        lastNanos = now;
        magnification += (wanted - magnification) * Math.min(1, dt * LEVEL_RATE);

        GemRenderGltfModel model = aims.models[k];
        if (model == null) {
            return;
        }
        int lens = model.layout().nodeTable().slotOfName(a.lensNode(mode));
        if (lens < 0 || !box(model.bounds(), lens)) {
            return;
        }
        // F -> view now: G = MV x m x F^-1 (pose stack = MV^-1).
        ViewmodelRenderer.aligned(def, s, rig, list, at, VMF);
        FL.set(VMF).mul(aims.frames[k]).mul(MountRender.rest(model)[lens]);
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
        if (r < 1e-6F) {
            return;
        }
        lensTan = r / dF;
        LocalGun.sightFlex(active, time, FLEX);
        driftX = (float) Math.tan(Math.toRadians(FLEX[0])) / lensTan;
        driftY = (float) Math.tan(Math.toRadians(FLEX[1])) / lensTan;
        Float er = mode.eyeRelief();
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
        lensTris = LENS_TRIS.computeIfAbsent(model, x -> new java.util.HashMap<>())
                .computeIfAbsent(lens, x -> lensTriangles(model, lens));
        LENS_VIEW.set(RenderSystem.getModelViewMatrix()).mul(m).mul(aims.frames[k]);
        lens(r);
    }

    /** Triangles whose dominant joint is {@code slot}, rest-posed, attachment model space ({@code x0 y0 z0 x1 ..}). */
    private static float[] lensTriangles(GemRenderGltfModel model, int slot) {
        Matrix4f rest = MountRender.rest(model)[slot];
        java.util.List<Float> out = new java.util.ArrayList<>();
        for (dev.engine_room.flywheel.api.model.Model.ConfiguredMesh c : model.model().meshes()) {
            if (!(c.mesh() instanceof com.wf.gemrender.gltf.GltfMesh gm)) {
                continue;
            }
            var g = gm.geometry();
            for (int t = 0; t + 2 < g.indexCount(); t += 3) {
                boolean on = true;
                for (int v = 0; v < 3 && on; v++) {
                    on = dominant(g, g.index(t + v)) == slot;
                }
                if (!on) {
                    continue;
                }
                for (int v = 0; v < 3; v++) {
                    int i = g.index(t + v);
                    rest.transformPosition(g.position(i, 0), g.position(i, 1), g.position(i, 2), LV);
                    out.add(LV.x);
                    out.add(LV.y);
                    out.add(LV.z);
                }
            }
        }
        float[] a = new float[out.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = out.get(i);
        }
        return a;
    }

    private static int dominant(com.wf.gemrender.gltf.MeshGeometry g, int i) {
        int packed = g.packedJoints(i), best = -1;
        float w = 0;
        for (int k = 0; k < com.wf.gemrender.gltf.skin.BoneAttributeCodec.INFLUENCES; k++) {
            float wk = g.weightChannel(i, k);
            if (wk > w) {
                w = wk;
                best = com.wf.gemrender.gltf.skin.BoneAttributeCodec.unpackJoint(packed, k);
            }
        }
        return best;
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

    /**
     * Picture, then reticle (drifted) / duplex and mask, on the lens triangles; uv = the vertex projected along its eye
     * ray onto the picture plane (centre {@link #C}, axes {@link #X} / {@link #Y}, radius {@code r}, view space).
     */
    private static void lens(float r) {
        if (lensTris == null || lensTris.length == 0) {
            return;
        }
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(OFFSET_FACTOR, OFFSET_UNITS);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        // Colour attachment origin bottom-left = picture +y up.
        lensPass(r, crop, crop, 0, 0);
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        AttachmentDef.Sight s = selectedSight;
        RenderSystem.setShaderTexture(0, s.reticle() != null ? s.reticle() : duplex());
        // reticleSize > 0: image width in the world; reticleZoom > 0 => at that magnification (second focal plane).
        float k = s.reticleSize() <= 0 ? 1 : pictureTan * (s.reticleZoom() > 0 ? magnification / s.reticleZoom() : 1)
                / (float) Math.tan(s.reticleSize() * ReticleMath.MOA_RAD / 2);
        lensPass(r, k, -k, driftX, driftY);
        if (s.mask() != null) {
            RenderSystem.setShaderTexture(0, s.mask());
            lensPass(r, 1, -1, 0, 0);
        }
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.polygonOffset(0, 0);
        RenderSystem.disablePolygonOffset();
        RenderSystem.depthMask(true);
        mv.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    /** Lens triangles, uv = {@code 0.5 + 0.5 (sx (lx - ox), sy (ly - oy))}; lens coords {@code lx, ly} in radii. */
    private static void lensPass(float r, float sx, float sy, float ox, float oy) {
        float[] tris = lensTris;
        float plane = C.dot(A);
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX);
        for (int i = 0; i < tris.length; i += 3) {
            LENS_VIEW.transformPosition(tris[i], tris[i + 1], tris[i + 2], LV);
            float along = LV.dot(A);
            float k = Math.abs(along) < 1e-6F ? 1 : plane / along;
            float dx = LV.x * k - C.x, dy = LV.y * k - C.y, dz = LV.z * k - C.z;
            float lx = (dx * X.x + dy * X.y + dz * X.z) / r, ly = (dx * Y.x + dy * Y.y + dz * Y.z) / r;
            b.addVertex(LV.x, LV.y, LV.z).setUv(0.5F + 0.5F * sx * (lx - ox), 0.5F + 0.5F * sy * (ly - oy));
        }
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    /** Default reticle texture: fine cross, heavy posts from 0.35 to the rim (lens coords over [-1, 1]). */
    private static ResourceLocation duplex() {
        if (!duplexReady) {
            com.mojang.blaze3d.platform.NativeImage img = new com.mojang.blaze3d.platform.NativeImage(DUPLEX_PX,
                    DUPLEX_PX, true);
            for (int y = 0; y < DUPLEX_PX; y++) {
                for (int x = 0; x < DUPLEX_PX; x++) {
                    float u = 2F * (x + 0.5F) / DUPLEX_PX - 1, v = 2F * (y + 0.5F) / DUPLEX_PX - 1;
                    float fine = 0.004F, post = 0.03F;
                    boolean line = Math.abs(v) < fine || Math.abs(u) < fine
                            || Math.abs(v) < post && Math.abs(u) > 0.35F || Math.abs(u) < post && Math.abs(v) > 0.35F;
                    img.setPixelRGBA(x, y, line ? 0xFF000000 : 0);
                }
            }
            Minecraft.getInstance().getTextureManager().register(DUPLEX,
                    new net.minecraft.client.renderer.texture.DynamicTexture(img));
            duplexReady = true;
        }
        return DUPLEX;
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
