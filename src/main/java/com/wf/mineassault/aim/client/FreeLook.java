package com.wf.mineassault.aim.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.wf.ahf.client.StanceClient;
import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.view.SpectateView;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Arma free look: key held => mouse turns the camera only (player rotation, aim, rounds unchanged); released => eases
 * back. Head follows ({@link StanceClient#look}: drawn head, synced, camera orbits the neck). Key + wheel in ADS =>
 * {@link LocalGun#scroll}. On foot only: vehicles own their free camera.
 */
public final class FreeLook {
    public static final KeyMapping KEY = new KeyMapping("key.mineassault.free_look", KeyConflictContext.IN_GAME,
            InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_4, "key.categories.mineassault");
    /** Head turn limits off the body, deg. */
    static final float YAW_MAX = 135, PITCH_MAX = 80;
    /** Return time constant, s: ~0.2 s to settle. */
    static final float RETURN_TAU = 0.05F;
    /** Head turn that fully leaves the sight picture, deg. */
    static final float AWAY_DEG = 15;

    private static float yaw, pitch;
    private static long lastNanos;

    private FreeLook() {
    }

    /** Mapping state, else GLFW: a modifier-key bind (Alt) never reports {@code isDown}. */
    static boolean down() {
        Minecraft mc = Minecraft.getInstance();
        return !KEY.isUnbound() && mc.screen == null && (KEY.isDown()
                || KEY.getKey().getType() == InputConstants.Type.KEYSYM
                && InputConstants.isKeyDown(mc.getWindow().getWindow(), KEY.getKey().getValue()));
    }

    private static boolean active(LocalPlayer p) {
        return down() && !p.isPassenger() && SpectateView.target() == null;
    }

    /** Mouse turn (vanilla units) while held: camera only; true => consumed. */
    public static boolean turn(LocalPlayer p, double yRot, double xRot) {
        if (!active(p)) {
            return false;
        }
        float z = LocalGun.lookZoom();
        float dYaw = (float) yRot * LocalGun.TURN_DEG / z;
        float dPitch = (float) xRot * LocalGun.TURN_DEG / z;
        yaw = Mth.clamp(yaw + dYaw, -YAW_MAX, YAW_MAX);
        pitch = clampPitch(pitch + dPitch, p.getXRot());
        if (dYaw != 0 || dPitch != 0) {
            LocalGun.freeLooked();
        }
        return true;
    }

    /**
     * Sight picture left, 0..1 eased over {@link #AWAY_DEG}: ADS pose pivots on the eye => a turned head keeps the
     * rear sight on screen centre (Arma: free look leaves optics).
     */
    public static float away() {
        return Ease.smooth(Math.min(1, (float) Math.hypot(yaw, pitch) / AWAY_DEG));
    }

    /** Off the body's {@code bodyPitch}: within {@link #PITCH_MAX} and the vanilla +-90 deg view. */
    static float clampPitch(float off, float bodyPitch) {
        return Mth.clamp(off, Math.max(-PITCH_MAX, -90 - bodyPitch), Math.min(PITCH_MAX, 90 - bodyPitch));
    }

    /** Released => exponential return, frame-timed. */
    public static void onFrame(RenderFrameEvent.Pre e) {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min((now - lastNanos) / 1e9F, 0.1F);
        lastNanos = now;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) {
            yaw = pitch = 0;
        } else if (!active(p)) {
            float k = (float) Math.exp(-dt / RETURN_TAU);
            yaw = Math.abs(yaw * k) < 0.01F ? 0 : yaw * k;
            pitch = Math.abs(pitch * k) < 0.01F ? 0 : pitch * k;
        }
        if (p != null) {
            StanceClient.look(yaw, clampPitch(pitch, p.getXRot()));
        }
    }

    /** Main camera of the local player only (feed / scope passes keep the body's view). */
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles e) {
        Minecraft mc = Minecraft.getInstance();
        if ((yaw == 0 && pitch == 0) || mc.player == null || e.getCamera() != mc.gameRenderer.getMainCamera()
                || mc.getCameraEntity() != mc.player) {
            return;
        }
        e.setYaw(e.getYaw() + yaw);
        e.setPitch(e.getPitch() + clampPitch(pitch, mc.player.getViewXRot((float) e.getPartialTick())));
    }

    public static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (down() && LocalGun.scroll(e.getScrollDeltaY())) {
            e.setCanceled(true);
        }
    }
}
