package com.wf.mineassault.camera.client;

import com.wf.mineassault.camera.CameraItem;
import com.wf.mineassault.camera.CameraPayloads;
import com.wf.mineassault.pack.def.CameraDef;
import com.wf.wflib.photo.api.client.CameraHud;
import com.wf.wflib.photo.api.client.CameraScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * The local camera hand. Hold right mouse to scope in (the view narrows to the photo's field of view and the shooting
 * display fills it, letterboxed to the photo's 16:9), wheel to zoom while scoped, left mouse = shutter (any time).
 * The server decides whether the shot happens ({@code CameraHandling}); this predicts the feedback.
 */
public final class LocalCamera {
    static final float EQUIP_TICKS = 8;
    static final float RAISE_TICKS = 6;
    private static final float ZOOM_STEP = 1.18f;
    /** Photo frame aspect (width / height). */
    private static final float FRAME = 16.0f / 9.0f;

    @Nullable
    static CameraItem item;
    static float equip;
    static float equipO;
    static float raise;
    static float raiseO;
    static float zoom = 1.0f;
    static float zoomTarget = 1.0f;
    static float zoomO = 1.0f;
    static float press;
    static float pressO;
    static float flash;
    static float flashO;

    /** True while the viewfinder fills the view. */
    public static boolean scoped() {
        return item != null && raise > 0.5f;
    }

    private LocalCamera() {
    }

    public static boolean held() {
        return item != null;
    }

    static float lerp(float pt, float o, float v) {
        return Mth.lerp(pt, o, v);
    }

    static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    public static void onTick(ClientTickEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        equipO = equip;
        raiseO = raise;
        zoomO = zoom;
        pressO = press;
        flashO = flash;
        CameraItem now = p != null && p.getMainHandItem().getItem() instanceof CameraItem c ? c : null;
        if (now == null) {
            item = null;
            equip = equipO = raise = raiseO = flash = flashO = press = pressO = 0;
            return;
        }
        if (item == null) {
            equip = equipO = 0;
            zoom = zoomO = zoomTarget = 1.0f;
        }
        item = now;
        boolean free = mc.screen == null;
        boolean rmb = free && mc.options.keyUse.isDown();
        equip = Math.min(1, equip + 1 / EQUIP_TICKS);
        raise = Mth.clamp(raise + (rmb ? 1 : -1) / RAISE_TICKS, 0, 1);
        zoom += (zoomTarget - zoom) * 0.4f;
        press = Math.max(0, press - 0.25f);
        flash = Math.max(0, flash - 0.2f);
    }

    /** Attack and use belong to the camera while it is held. */
    public static void onInteract(InputEvent.InteractionKeyMappingTriggered e) {
        if (item != null && (e.isUseItem() || e.isAttack())) {
            e.setCanceled(true);
            e.setSwingHand(false);
            LocalPlayer p = Minecraft.getInstance().player;
            // The shutter: left click (the click event, so a quick tap between ticks still counts).
            if (e.isAttack() && p != null && !p.getCooldowns().isOnCooldown(item)) {
                PacketDistributor.sendToServer(new CameraPayloads.Fire(zoom));
                press = 1;
                flash = 1;
            }
        }
    }

    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (item != null && raise > 0.5f && e.getScrollDeltaY() != 0) {
            float z = zoomTarget * (float) Math.pow(ZOOM_STEP, Math.signum(e.getScrollDeltaY()));
            zoomTarget = Mth.clamp(z, 1.0f, item.def().zoomMax());
            e.setCanceled(true);
        }
    }

    /** Scoped: the world is drawn at the photo's field of view (corrected so its 16:9 frame fits the window). */
    public static void onFov(ViewportEvent.ComputeFov e) {
        if (item == null || !e.usedConfiguredFov()) {
            return;
        }
        float r = smooth(lerp((float) e.getPartialTick(), raiseO, raise));
        if (r <= 0) {
            return;
        }
        CameraDef def = item.def();
        Minecraft mc = Minecraft.getInstance();
        double aspect = (double) mc.getWindow().getWidth() / mc.getWindow().getHeight();
        double photo = Math.toRadians(def.fov() / lerp((float) e.getPartialTick(), zoomO, zoom));
        // a window narrower than 16:9 shows the frame at its width, so the frame covers only part of the height
        double frameShare = Math.min(1.0, aspect / FRAME);
        double window = Math.toDegrees(2 * Math.atan(Math.tan(photo / 2) / frameShare));
        e.setFOV(Mth.lerp(r, e.getFOV(), window));
    }

    /** The viewfinder: letterbox to the photo frame, the shooting display inside it, a white flash on the shot. */
    public static void renderOverlay(GuiGraphics g, DeltaTracker delta) {
        if (item == null) {
            return;
        }
        float pt = delta.getGameTimeDeltaPartialTick(true);
        float r = smooth(lerp(pt, raiseO, raise));
        int w = g.guiWidth();
        int h = g.guiHeight();
        int fw = Math.min(w, Math.round(h * FRAME));
        int fh = Math.min(h, Math.round(w / FRAME));
        int fx = (w - fw) / 2;
        int fy = (h - fh) / 2;
        if (r > 0.02f) {
            int bars = ((int) (r * 255) << 24);
            g.fill(0, 0, w, fy, bars);
            g.fill(0, fy + fh, w, h, bars);
            g.fill(0, fy, fx, fy + fh, bars);
            g.fill(fx + fw, fy, w, fy + fh, bars);
            if (r > 0.85f) {
                LocalPlayer p = Minecraft.getInstance().player;
                CameraDef def = item.def();
                float z = lerp(pt, zoomO, zoom);
                g.pose().pushPose();
                g.pose().translate(fx, fy, 0);
                // The display's own pixel size, not the frame's: a 640-wide design space keeps text near vanilla size.
                int dw = Math.max(CameraHud.WIDTH, 640);
                int dh = Math.round(dw / FRAME);
                g.pose().scale(fw / (float) dw, fh / (float) dh, 1.0f);
                CameraHud.draw(g, CameraHud.Info.of(p, def.fov() / z, z, CameraScreen.shots()), dw, dh);
                g.pose().popPose();
            }
        }
        // Scoped in, the flash fills the viewfinder frame; at the hip it is on the back screen only (CameraViewmodel).
        float f = lerp(pt, flashO, flash);
        if (f > 0.01f && r > 0.85f) {
            g.fill(fx, fy, fx + fw, fy + fh, ((int) (f * 150) << 24) | 0xFFFFFF);
        }
    }
}
