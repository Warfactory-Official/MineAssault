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
 * Gun held: vanilla {@code bobView} (world + hand share it) x {@link #scale}. Walk sway on the gun: TACZ
 * {@code rifle_default} {@code walk_*} curves, view space. {@link #sway} (m) in the pose; {@link #swing} (deg) drawn
 * only: shots, crosshair, wall keep the aim. {@code walk}, {@code bob}: interpolated player fields. {@code bob}
 * saturates at 0.1 walking == sprinting => sprint from the pose weight.
 * Variations from TACZ: phase = absolute {@code walkDist} (foot strike = integer, shared with {@code WalkSway}), no
 * anchor; pistols share the rifle curves; sprint = same curves on the carry, no {@code run} clip.
 */
public final class ViewBob {
    /** Sway weight under an action clip, fire included. */
    static final float ACTION_WEIGHT = 0.2F;
    /** Action + gait weight time constant, s. */
    static final float TAU_S = 0.12F;
    /** Walk weight time constant, s. */
    static final float SETTLE_TAU_S = 0.15F;
    /** Oscillation gain at sprint 1; means fade: carry pose tuned without them. */
    static final float SPRINT_GAIN = 0.5F;
    static final int FORWARD = 0, BACK = 1, SIDE = 2;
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

        float at(int i, float u, float gain, float meanWeight) {
            float v = Mth.catmullrom(u, k[(i + N - 1) % N], k[i], k[(i + 1) % N], k[(i + 2) % N]);
            return mean * meanWeight + (v - mean) * gain;
        }
    }

    /** {@code yaw}: deg, + = muzzle left. {@code roll}: deg clockwise. {@code x, y, z}: view m. */
    private record Gait(Curve yaw, Curve roll, Curve x, Curve y, Curve z) {
    }

    private static final Curve SMALL_ROLL = Curve.of(-0.22F, -0.22F, -0.22F, -0.20F, -0.13F, -0.05F, 0.03F, 0.14F, 0.21F,
            0.21F, 0.16F, 0.10F, 0.01F, -0.06F, -0.14F, -0.20F, -0.24F, -0.27F, -0.26F, -0.24F);
    private static final Curve SMALL_X = Curve.of(0, 0.0019F, 0.0044F, 0.0069F, 0.0069F, 0.0069F, 0.0062F, 0.0056F,
            0.0044F, 0.0025F, 0, -0.0019F, -0.0044F, -0.0063F, -0.0069F, -0.0062F, -0.0056F, -0.0050F, -0.0037F, -0.0019F);
    private static final Gait[] GAITS = {
            new Gait(
                    Curve.of(0, 0.69F, 1.29F, 1.71F, 1.97F, 2.02F, 1.96F, 1.67F, 1.31F, 0.88F, 0.48F, 0, -0.75F, -1.44F,
                            -1.75F, -1.87F, -1.84F, -1.75F, -1.47F, -0.79F),
                    Curve.of(-1.53F, -1.78F, -2.05F, -2.32F, -2.58F, -2.87F, -3.11F, -3.25F, -3.21F, -3.09F, -2.85F,
                            -2.55F, -2.25F, -1.96F, -1.71F, -1.52F, -1.34F, -1.26F, -1.23F, -1.34F),
                    Curve.of(-0.0076F, -0.0082F, -0.0087F, -0.0090F, -0.0092F, -0.0093F, -0.0093F, -0.0094F, -0.0088F,
                            -0.0083F, -0.0076F, -0.0066F, -0.0055F, -0.0046F, -0.0044F, -0.0044F, -0.0044F, -0.0044F,
                            -0.0049F, -0.0062F),
                    Curve.of(-0.0320F, -0.0261F, -0.0173F, -0.0106F, -0.0081F, -0.0077F, -0.0083F, -0.0159F, -0.0276F,
                            -0.0319F, -0.0320F, -0.0261F, -0.0173F, -0.0106F, -0.0081F, -0.0077F, -0.0083F, -0.0159F,
                            -0.0276F, -0.0319F),
                    Curve.of(0.0397F, 0.0397F, 0.0397F, 0.0396F, 0.0396F, 0.0397F, 0.0397F, 0.0400F, 0.0397F, 0.0397F,
                            0.0397F, 0.0397F, 0.0397F, 0.0396F, 0.0396F, 0.0397F, 0.0397F, 0.0400F, 0.0397F, 0.0397F)),
            new Gait(
                    Curve.of(0, 0.16F, 0.39F, 0.56F, 0.65F, 0.69F, 0.68F, 0.53F, 0.33F, 0.18F, 0, -0.19F, -0.40F, -0.56F,
                            -0.66F, -0.67F, -0.64F, -0.52F, -0.35F, -0.15F),
                    SMALL_ROLL,
                    SMALL_X,
                    Curve.of(-0.0044F, -0.0006F, 0.0050F, 0.0088F, 0.0100F, 0.0100F, 0.0087F, 0.0044F, 0, -0.0037F,
                            -0.0044F, -0.0006F, 0.0050F, 0.0088F, 0.0100F, 0.0100F, 0.0087F, 0.0044F, 0, -0.0031F),
                    Curve.of(0.0213F, 0.0225F, 0.0244F, 0.0256F, 0.0263F, 0.0262F, 0.0256F, 0.0231F, 0.0212F, 0.0213F,
                            0.0225F, 0.0238F, 0.0250F, 0.0256F, 0.0263F, 0.0262F, 0.0256F, 0.0244F, 0.0225F, 0.0219F)),
            new Gait(
                    Curve.of(0, 0.22F, 0.53F, 0.77F, 0.88F, 0.92F, 0.88F, 0.64F, 0.34F, 0.18F, 0, -0.24F, -0.52F, -0.73F,
                            -0.85F, -0.85F, -0.82F, -0.70F, -0.48F, -0.20F),
                    SMALL_ROLL,
                    SMALL_X,
                    Curve.of(-0.0262F, -0.0219F, -0.0162F, -0.0125F, -0.0113F, -0.0113F, -0.0125F, -0.0169F, -0.0219F,
                            -0.0250F, -0.0263F, -0.0225F, -0.0163F, -0.0119F, -0.0106F, -0.0106F, -0.0119F, -0.0163F,
                            -0.0219F, -0.0244F),
                    Curve.of(0.0081F, 0.0100F, 0.0119F, 0.0131F, 0.0131F, 0.0131F, 0.0131F, 0.0106F, 0.0081F, 0.0088F,
                            0.0100F, 0.0106F, 0.0119F, 0.0131F, 0.0131F, 0.0131F, 0.0131F, 0.0112F, 0.0100F, 0.0087F))};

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

    /** Eases {@code w} (sum 1) toward the gait of motion {@code (dx, dz)} at {@code yawDeg}; no motion => held. */
    static void gait(float dx, float dz, float yawDeg, float dt, float[] w) {
        float len = Mth.sqrt(dx * dx + dz * dz);
        if (len < 1e-3F) {
            return;
        }
        float yaw = ViewmodelMath.rad(yawDeg);
        float along = (dz * Mth.cos(yaw) - dx * Mth.sin(yaw)) / len;
        int g = along >= DIAGONAL ? FORWARD : along <= -DIAGONAL ? BACK : SIDE;
        for (int i = 0; i < w.length; i++) {
            w[i] = approach(w[i], i == g ? 1 : 0, dt);
        }
    }

    /** Translation, view m. {@code gait}: weights by {@link #FORWARD}, {@link #BACK}, {@link #SIDE}. */
    static Vector3f sway(float walk, float amp, float sprint, float[] gait, Vector3f out) {
        return amp <= 0 ? out.zero() : out.set(channel(Gait::x, walk, amp, sprint, gait),
                channel(Gait::y, walk, amp, sprint, gait), channel(Gait::z, walk, amp, sprint, gait));
    }

    /** Rotation, deg: {@code x} = yaw, muzzle left; {@code y} = roll, clockwise. */
    static Vector3f swing(float walk, float amp, float sprint, float[] gait, Vector3f out) {
        return amp <= 0 ? out.zero() : out.set(channel(Gait::yaw, walk, amp, sprint, gait),
                channel(Gait::roll, walk, amp, sprint, gait), 0);
    }

    private static float channel(Function<Gait, Curve> c, float walk, float amp, float sprint, float[] gait) {
        float t = Mth.positiveModulo(walk / 2, 1F) * N;
        int i = Math.min((int) t, N - 1);
        float sum = 0;
        for (int g = 0; g < GAITS.length; g++) {
            sum += gait[g] * c.apply(GAITS[g]).at(i, t - i, 1 + SPRINT_GAIN * sprint, 1 - sprint);
        }
        return sum * amp;
    }
}
