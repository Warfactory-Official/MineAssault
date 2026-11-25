package com.wf.mineassault.wear;

/** Wear accumulator, seeded part pick, failure rolls. Stateless, deterministic on both sides. */
public final class WearMath {
    private static final long PICK = 0x9E3779B97F4A7C15L;
    private static final long MISFIRE = 0x6D6973666972L;

    private WearMath() {
    }

    /** {@code acc + amount} split into whole points and the remainder in {@code [0, 1)}. */
    public record Step(int points, float acc) {
    }

    public static Step accumulate(float acc, float amount) {
        float a = acc + Math.max(amount, 0);
        int n = (int) Math.floor(a);
        return new Step(n, a - n);
    }

    /** {@code [0, 1)}; SplitMix64 finaliser. */
    public static double unit(long seed) {
        long z = seed;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return (z >>> 11) * 0x1.0p-53;
    }

    /** Index into {@code weights} for point {@code point} of gun {@code serial}; weights all 0 => -1. */
    public static int pick(long serial, long point, float[] weights) {
        double total = 0;
        for (float w : weights) {
            total += w;
        }
        if (!(total > 0)) {
            return -1;
        }
        double u = unit(serial * PICK + point) * total;
        for (int i = 0; i < weights.length; i++) {
            u -= weights[i];
            if (u < 0) {
                return i;
            }
        }
        return weights.length - 1;
    }

    /** {@code 1 - prod(1 - p_i)}. */
    public static float any(float... chances) {
        double keep = 1;
        for (float p : chances) {
            keep *= 1 - Math.clamp(p, 0, 1);
        }
        return (float) (1 - keep);
    }

    /** Misfire draw of a shot seed; independent of the jam draw. */
    public static double misfireUnit(long shotSeed) {
        return unit(shotSeed ^ MISFIRE);
    }
}
