package com.wf.mineassault.view;

import com.wf.mineassault.aim.Ease;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wf.mineassault.gun.client.LocalGun;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * World camera while strafing left / right or backing up with a gun: Arma 3 camera bone of the run Dl / Dr / Db moves
 * ({@code tools/malib/a3_camera.py} -> {@code view/strafe_camera.json}), added to {@code bobView}'s view transform.
 * Looks (yaw / pitch) stay the player's: rotation means removed. Fades out with ADS, eases between directions.
 */
public final class StrafeCamera {
    private static final String RES = "/assets/mineassault/view/strafe_camera.json";
    private static final int LEFT = 0, RIGHT = 1, BACK = 2;
    private static final String[] NAMES = {"left", "right", "back"};
    private static final float[][][] CURVES = load();
    private static final float[] WEIGHT = new float[3];
    private static long lastNanos;

    private StrafeCamera() {
    }

    private static float[][][] load() {
        try (var in = new InputStreamReader(StrafeCamera.class.getResourceAsStream(RES), StandardCharsets.UTF_8)) {
            JsonObject moves = new Gson().fromJson(in, JsonObject.class).getAsJsonObject("moves");
            float[][][] out = new float[NAMES.length][][];
            for (int i = 0; i < NAMES.length; i++) {
                JsonObject m = moves.getAsJsonObject(NAMES[i]);
                out[i] = new float[4][];
                String[] ch = {"x", "y", "roll", "pitch"};
                for (int c = 0; c < 4; c++) {
                    var a = m.getAsJsonArray(ch[c]);
                    out[i][c] = new float[a.size()];
                    for (int k = 0; k < a.size(); k++) {
                        out[i][c][k] = a.get(k).getAsFloat();
                    }
                }
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Periodic Catmull-Rom of {@code k} at cycle fraction {@code u}. */
    static float at(float[] k, float u) {
        int n = k.length;
        float t = Mth.positiveModulo(u, 1F) * n;
        int i = Math.min((int) t, n - 1);
        return Mth.catmullrom(t - i, k[(i + n - 1) % n], k[i], k[(i + 1) % n], k[(i + 2) % n]);
    }

    /** Direction weights {left, right, back} of motion {@code (dx, dz)} at {@code yawDeg}; 0 below the diagonal. */
    static void directions(float dx, float dz, float yawDeg, float[] out) {
        float len = Mth.sqrt(dx * dx + dz * dz);
        if (len < 1e-3F) {
            out[LEFT] = out[RIGHT] = out[BACK] = 0;
            return;
        }
        float yaw = ViewmodelMath.rad(yawDeg);
        float along = (dz * Mth.cos(yaw) - dx * Mth.sin(yaw)) / len;
        float right = (-dx * Mth.cos(yaw) - dz * Mth.sin(yaw)) / len;
        float span = 1 - ViewBob.DIAGONAL;
        out[LEFT] = Math.max(0, (-right - ViewBob.DIAGONAL) / span);
        out[RIGHT] = Math.max(0, (right - ViewBob.DIAGONAL) / span);
        out[BACK] = Math.max(0, (-along - ViewBob.DIAGONAL) / span);
    }

    /** {@code bobView} tail: view transform of the local player's strafe. */
    public static void apply(PoseStack pose, float pt) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        long now = System.nanoTime();
        float dt = Mth.clamp((now - lastNanos) / 1e9F, 0, 0.25F);
        lastNanos = now;
        if (p == null || mc.getCameraEntity() != p || LocalGun.held() == null || !mc.options.bobView().get()) {
            WEIGHT[LEFT] = WEIGHT[RIGHT] = WEIGHT[BACK] = 0;
            return;
        }
        float[] target = new float[3];
        directions((float) (p.getX() - p.xo), (float) (p.getZ() - p.zo), p.getYRot(), target);
        float moving = Math.min(Mth.lerp(pt, p.oBob, p.bob) * 10, 1);
        float amp = moving * (1 - Ease.smooth(LocalGun.ads(pt)));
        float walk = p.walkDist + (p.walkDist - p.walkDistO) * pt;
        float x = 0, y = 0, roll = 0, pitch = 0;
        for (int d = 0; d < WEIGHT.length; d++) {
            WEIGHT[d] = ViewBob.approach(WEIGHT[d], target[d], dt);
            float w = WEIGHT[d] * amp;
            if (w < 1e-4F) {
                continue;
            }
            float u = walk / 2;
            x += w * at(CURVES[d][0], u);
            y += w * at(CURVES[d][1], u);
            roll += w * at(CURVES[d][2], u);
            pitch += w * at(CURVES[d][3], u);
        }
        pose.translate(-x, -y, 0);
        pose.mulPose(Axis.ZP.rotationDegrees(roll));
        pose.mulPose(Axis.XP.rotationDegrees(-pitch));
    }
}
