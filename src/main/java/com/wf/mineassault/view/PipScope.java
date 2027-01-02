package com.wf.mineassault.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wf.ahf.stance.AhfStance;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import com.wf.mineassault.aim.client.RangeReadout;
import com.wf.mineassault.aim.client.SightControl;
import com.wf.mineassault.attach.Sights;
import com.wf.mineassault.attach.Tree;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.client.ClientConfig;
import com.wf.mineassault.pack.def.AttachmentDef;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Sensor;
import com.wf.wflib.cam.api.CameraMode;
import com.wf.wflib.sight.api.client.PipLens;
import com.wf.wflib.sight.api.client.ScopeMath;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.List;

/**
 * MineAssault's {@link PipLens}: active sight from {@link SightControl}, lens of its mount model in the hand pass,
 * camera = main camera position, player view + aim offset - shake, AHF roll.
 */
public final class PipScope {
    /** Below this ADS progress no pass runs (lens far off the eye => black anyway). */
    private static final float MIN_ADS = 0.02F;
    static final int LABEL_ARGB = 0xFFFF3B30;
    private static final PipLens LENS = new PipLens();
    public static final float[] HOLE = LENS.hole;
    public static final float[] LENS_PX = LENS.lensPx;
    /** Mode of the shown sight's mount ({@code Mount.sensor}); null => plain. */
    @Nullable
    static CameraMode sensor;
    /** tan of the screen picture's field stop: 4x => 13 deg, 9x => 6 deg. */
    private static final float SCREEN_FIELD_TAN = 0.466F;
    private static boolean fullscreen;
    @Nullable
    private static String label;
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final PipLens.Label LABEL = (x, y, h) -> RangeReadout.draw(label, IDENTITY,
            x, y, h, LABEL_ARGB, true);
    private static final float[] OFF = new float[2];
    private static final float[] SHAKE = new float[3];
    private static final float[] FLEX = new float[2];
    private static float camPt;
    private static final PipLens.Pose POSE = out -> {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        // Same call GameRenderer makes this frame (idempotent); a fresh Camera never ticks => eye height 0.
        Camera cam = mc.gameRenderer.getMainCamera();
        cam.setup(mc.level, mc.getCameraEntity() != null ? mc.getCameraEntity() : p, false, false, camPt);
        LocalGun.offset(mc, mc.getTimer().getGameTimeDeltaPartialTick(false), OFF);
        ViewmodelRenderer.turnLag(OFF);
        // ComputeCameraAngles (shake) runs after this pass.
        if (!ViewmodelRenderer.shake(SHAKE)) {
            SHAKE[0] = SHAKE[1] = SHAKE[2] = 0;
        }
        Vec3 pos = cam.getPosition();
        out[0] = pos.x;
        out[1] = pos.y;
        out[2] = pos.z;
        // Player view, not cam: cam carries the ADS view lock (LocalGun#sightFollow) => OFF twice.
        out[3] = p.getViewYRot(camPt) + OFF[0] - SHAKE[0];
        out[4] = p.getViewXRot(camPt) + OFF[1] - SHAKE[1];
        out[5] = AhfStance.cameraRoll(p, camPt) - SHAKE[2];
    };

    private static final Matrix4f FL = new Matrix4f();
    private static final Matrix4f G = new Matrix4f();
    private static final Matrix4f VMF = new Matrix4f();
    private static final Matrix4f LV = new Matrix4f();

    private PipScope() {
    }

    /** Shown sight is {@code fullscreen} this frame ({@link CluScreen} draws it). */
    static boolean fullscreen() {
        return fullscreen;
    }

    /** Fullscreen picture: rectangle of half-size {@code rx, ry} window px at {@code (cx, cy)}. */
    static void screen(float cx, float cy, float rx, float ry) {
        LENS.screen(cx, cy, rx, ry, SCREEN_FIELD_TAN, FLEX);
    }

    /** Scope picture drawn this frame. */
    public static boolean shown() {
        return LENS.shown();
    }

    public static float magnification() {
        return LENS.magnification();
    }

    public static int level() {
        return LENS.level();
    }

    /** Next / previous zoom level of the shown PiP sight. */
    public static void cycle(int dir) {
        LENS.cycle(dir);
    }

    /** Ctrl + wheel while aiming through a multi-level PiP sight: {@link ScopeMath#ZOOM_STEP} per notch, not hotbar. */
    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (Screen.hasControlDown() && LocalGun.ads(0) > 0.5F && LENS.scroll(e.getScrollDeltaY())) {
            e.setCanceled(true);
        }
    }

    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        LENS.close();
    }

    /** Scope pass for this frame, from last frame's lens; after {@code LocalGun.onFrame} (recoil). */
    public static void onFrame(RenderFrameEvent.Pre e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        camPt = e.getPartialTick().getGameTimeDeltaPartialTick(true);
        fullscreen = false;
        boolean active = p != null && mc.options.getCameraType().isFirstPerson()
                && LocalGun.ads(e.getPartialTick().getGameTimeDeltaPartialTick(false)) >= MIN_ADS;
        LENS.frame(e.getPartialTick(), active, ClientConfig.SCOPE_RESOLUTION.get(), p, POSE);
    }

    /**
     * Hand pass, after the gun and its mounts: lens of the active sight when PiP, from {@code m} (gun model -> pose
     * space) and {@code aims} (this frame's mount frames), and draws last pass's picture on it.
     */
    static void hand(GunDef def, GunState s, GunRig rig, Matrix4f m, float time,
                     MountRender.Aims aims) {
        List<Sights.Sight> list = SightControl.list(def, s);
        int at = Math.clamp(SightControl.active(), 0, list.size() - 1);
        Sights.Sight active = list.get(at);
        int k = active.path() == null || active.weapon() ? -1 : at - (list.getFirst().path() == null ? 1 : 0);
        AttachmentDef a = active.pip() && k >= 0 && k < aims.count
                ? Tree.mount(s.attachments(), active.path()).def() : null;
        AttachmentDef.Sight mode = a == null ? null : a.sight(active.channel());
        Mount mount = a == null ? null : Tree.mount(s.attachments(), active.path());
        Sensor picture = mount == null ? null : a.sensor(mount.sensor());
        sensor = picture == null ? null : picture.mode();
        label = a == null ? null : RangeReadout.label(s, active);
        LENS.select(a, mode, sensor, label == null ? null : LABEL);
        if (a == null) {
            return;
        }
        if (mode.fullscreen()) {
            fullscreen = true;
            LocalGun.sightFlex(active, time, FLEX);
            return;
        }
        GemRenderGltfModel model = aims.models[k];
        if (model == null) {
            LENS.miss();
            return;
        }
        int lens = model.layout().nodeTable().slotOfName(a.lensNode(mode));
        // F -> view now: G = MV x m x F^-1 (pose stack = MV^-1).
        ViewmodelRenderer.aligned(def, s, rig, list, at, VMF);
        FL.set(VMF).mul(aims.frames[k]);
        G.set(RenderSystem.getModelViewMatrix()).mul(m).mul(VMF.invertAffine());
        LV.set(RenderSystem.getModelViewMatrix()).mul(m).mul(aims.frames[k]);
        LocalGun.sightFlex(active, time, FLEX);
        LENS.draw(model, lens, FL, G, LV, RenderSystem.getProjectionMatrix(), FLEX);
    }

    /** {@link PipLens#lensPx} of the picture in the hand pass; null none. */
    static float[] lensPx() {
        return LENS.optic() == null || !LENS.shown() ? null : LENS.lensPx;
    }

    /** {@code cpu ms/frame, gpu ms/frame, samples} since the last call; resets; first call starts GPU timing. */
    public static String stats() {
        return LENS.stats();
    }
}
