package com.wf.mineassault.view;

import com.wf.mineassault.aim.Ease;
import com.wf.mineassault.gun.client.LocalGun;
import com.wf.mineassault.pack.def.GunAction;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.function.Function;

/**
 * Gun held: vanilla {@code bobView} (world + hand share it) x {@link #scale}. Gait on the gun, low ready (user
 * 2026-12-23): {@link #sway} (m) in the pose; {@link #swing} (deg) drawn only: shots, crosshair, wall keep the aim.
 * Phase = absolute {@code walkDist}: foot strike = integer, shared with {@code WalkSway}. {@code RUN} zero-mean:
 * rides {@link WeaponPose}'s carry. {@code bob} saturates at 0.1 walking == sprinting => sprint from the pose weight.
 */
public final class ViewBob {
    /** Sway weight under an action clip, fire included. */
    static final float ACTION_WEIGHT = 0.2F;
    /** Action + gait weight time constant, s. */
    static final float TAU_S = 0.12F;
    /** Walk weight time constant, s. */
    static final float SETTLE_TAU_S = 0.15F;
    static final float STEP_VARIATION = 0.13F;
    /** cos 67.5 deg: diagonal = forward / back. */
    static final float DIAGONAL = 0.38F;
    /** Knots per period (2 {@code walkDist}). */
    private static final int N = 20;

    /** Periodic Catmull-Rom knots. */
    private record Curve(float[] k, float mean) {
        static Curve of(float... k) {
            float sum = 0;
            for (float v : k) {
                sum += v;
            }
            return new Curve(k, sum / N);
        }

        float at(int i, float u, float gain) {
            float v = Mth.catmullrom(u, k[(i + N - 1) % N], k[i], k[(i + 1) % N], k[(i + 2) % N]);
            return mean + (v - mean) * gain;
        }
    }

    /** {@code yaw}: deg, + = muzzle left. {@code pitch}: deg, muzzle up. {@code roll}: deg clockwise. {@code x, y, z}: view m. */
    private record Gait(Curve yaw, Curve pitch, Curve roll, Curve x, Curve y, Curve z) {
    }

    private static final Gait WALK = new Gait(
            Curve.of(1.2F, 1.41F, 1.64F, 1.86F, 2.04F, 2.17F, 2.23F, 2.22F, 2.14F, 2, 1.81F, 1.59F, 1.36F,
                    1.14F, 0.96F, 0.83F, 0.77F, 0.78F, 0.86F, 1),
            Curve.of(-1.11F, -0.83F, -0.72F, -0.94F, -1.44F, -2.03F, -2.45F, -2.53F, -2.24F, -1.7F, -1.13F,
                    -0.83F, -0.72F, -0.93F, -1.44F, -2.03F, -2.45F, -2.53F, -2.24F, -1.7F),
            Curve.of(-2.4F, -2.02F, -1.62F, -1.22F, -0.83F, -0.49F, -0.25F, -0.14F, -0.16F, -0.32F, -0.59F,
                    -0.98F, -1.38F, -1.78F, -2.17F, -2.51F, -2.75F, -2.86F, -2.84F, -2.68F),
            Curve.of(-0.0151F, -0.0133F, -0.0112F, -0.0092F, -0.0074F, -0.0059F, -0.005F, -0.0047F, -0.005F,
                    -0.006F, -0.0074F, -0.0094F, -0.0114F, -0.0134F, -0.0152F, -0.0167F, -0.0176F, -0.0179F,
                    -0.0176F, -0.0166F),
            Curve.of(-0.0202F, -0.0247F, -0.0255F, -0.0239F, -0.0204F, -0.0159F, -0.012F, -0.0101F, -0.011F,
                    -0.0143F, -0.019F, -0.0241F, -0.0253F, -0.0242F, -0.0212F, -0.0171F, -0.0133F, -0.0116F,
                    -0.0124F, -0.0156F),
            Curve.of(0.0183F, 0.02F, 0.0211F, 0.0215F, 0.021F, 0.02F, 0.0189F, 0.0178F, 0.0171F, 0.0166F,
                    0.0161F, 0.0153F, 0.0144F, 0.0133F, 0.0123F, 0.0115F, 0.0115F, 0.0122F, 0.0139F, 0.016F));
    private static final Gait RUN = new Gait(
            Curve.of(-1.66F, -0.71F, 0.38F, 1.43F, 2.33F, 3.01F, 3.39F, 3.45F, 3.16F, 2.56F, 1.71F, 0.7F,
                    -0.39F, -1.43F, -2.34F, -3.02F, -3.4F, -3.45F, -3.16F, -2.57F),
            Curve.of(0.67F, 1.76F, 2.46F, 2.27F, 1.16F, -0.43F, -1.88F, -2.6F, -2.29F, -1.07F, 0.57F, 1.76F,
                    2.47F, 2.27F, 1.17F, -0.43F, -1.88F, -2.6F, -2.29F, -1.07F),
            Curve.of(-2.63F, -1.71F, -0.62F, 0.49F, 1.56F, 2.5F, 3.21F, 3.61F, 3.66F, 3.34F, 2.69F, 1.7F,
                    0.62F, -0.5F, -1.57F, -2.51F, -3.22F, -3.62F, -3.66F, -3.34F),
            Curve.of(-0.0112F, -0.0066F, -0.0011F, 0.0044F, 0.0095F, 0.0137F, 0.0166F, 0.0179F, 0.0174F,
                    0.0152F, 0.0115F, 0.0066F, 0.0011F, -0.0044F, -0.0096F, -0.0138F, -0.0167F, -0.0179F,
                    -0.0174F, -0.0152F),
            Curve.of(-0.0028F, -0.0117F, -0.0144F, -0.0119F, -0.0055F, 0.003F, 0.0108F, 0.0153F, 0.0148F,
                    0.0093F, 0.0008F, -0.0098F, -0.0137F, -0.0124F, -0.0072F, 0.0002F, 0.0073F, 0.0113F,
                    0.0107F, 0.0057F),
            Curve.of(0.0034F, 0.0091F, 0.0135F, 0.0156F, 0.0153F, 0.0129F, 0.0094F, 0.0058F, 0.0028F, 0.0005F,
                    -0.0013F, -0.0034F, -0.006F, -0.0089F, -0.012F, -0.0143F, -0.0152F, -0.0137F, -0.0097F,
                    -0.0038F));

    private ViewBob() {
    }

    /** Bob scale of eased sprint + ADS: sprint only, none in ADS. */
    static float scale(float sprint, float ads) {
        return sprint * (1 - ads);
    }

    /** {@code bobView}'s lerped {@code bob}; camera = local player with a gun => x {@link #scale}. */
    public static float world(float bob, float pt) {
        Minecraft mc = Minecraft.getInstance();
        return LocalGun.held() == null || mc.getCameraEntity() != mc.player ? bob
                : bob * scale(Ease.smooth(LocalGun.sprint(pt)), Ease.smooth(LocalGun.ads(pt)));
    }

    /** Sway scale [0, 1]; 0 at full ADS or bob option off. {@code walk}: {@link #settle}. {@code stance}: {@code Sway.stanceFactor}. */
    static float amplitude(boolean bobView, float walk, float ads, float action, float stance) {
        return bobView ? walk * (1 - ads) * action * stance : 0;
    }

    /** Walk weight eased toward {@code bob}: second pole on vanilla's 0.6 / tick decay => no kink when walking stops. */
    static float settle(float cur, float bob, float dt) {
        float target = Math.min(bob * 10, 1);
        return target + (cur - target) * (float) Math.exp(-dt / SETTLE_TAU_S);
    }

    static float actionTarget(@Nullable GunAction a) {
        return a == null ? 1 : ACTION_WEIGHT;
    }

    static float approach(float cur, float target, float dt) {
        return target + (cur - target) * (float) Math.exp(-dt / TAU_S);
    }

    /** Translation, view m. */
    static Vector3f sway(float walk, float amp, float sprint, Vector3f out) {
        return amp <= 0 ? out.zero() : out.set(channel(Gait::x, walk, amp, sprint), channel(Gait::y, walk, amp, sprint),
                channel(Gait::z, walk, amp, sprint));
    }

    /** Rotation, deg: {@code x} = yaw, muzzle left; {@code y} = roll, clockwise; {@code z} = pitch, muzzle up. */
    static Vector3f swing(float walk, float amp, float sprint, Vector3f out) {
        return amp <= 0 ? out.zero() : out.set(channel(Gait::yaw, walk, amp, sprint),
                channel(Gait::roll, walk, amp, sprint), channel(Gait::pitch, walk, amp, sprint));
    }

    private static float channel(Function<Gait, Curve> c, float walk, float amp, float sprint) {
        float t = Mth.positiveModulo(walk / 2, 1F) * N;
        int i = Math.min((int) t, N - 1);
        float gain = stepGain(walk);
        return amp * Mth.lerp(sprint, c.apply(WALK).at(i, t - i, gain), c.apply(RUN).at(i, t - i, gain));
    }

    /** Oscillation gain 1 +- {@link #STEP_VARIATION}, one value per foot strike, eased between strikes. */
    static float stepGain(float walk) {
        int step = Mth.floor(walk);
        return 1 + STEP_VARIATION * Mth.lerp(Ease.smooth(walk - step), noise(step), noise(step + 1));
    }

    private static float noise(int step) {
        return 2 * Mth.frac(Mth.sin(step * 12.9898F) * 437.5453F) - 1;
    }
}
