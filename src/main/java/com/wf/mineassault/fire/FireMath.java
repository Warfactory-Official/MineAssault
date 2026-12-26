package com.wf.mineassault.fire;

import com.wf.wflib.core.api.Seeded;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;


/** Shot validation + spread math; pure. Times in client clock ticks. */
public final class FireMath {
    /** Relative cadence tolerance: float {@code subTick} on the wire, heat-rate drift over the latency. */
    static final double CADENCE_EPS = 1.0e-3;

    private FireMath() {
    }

    /** Client ticks between shots. */
    public static double interval(float rpm) {
        return 1200.0 / rpm;
    }

    public static boolean cadenceOk(double lastShot, double t, double interval) {
        return Double.isNaN(lastShot) || t - lastShot >= interval * (1 - CADENCE_EPS);
    }

    /** {@code min |d - a p|} over {@code a} in {@code [aMin, aMax]}: sway of unknown amplitude along pattern {@code p}. */
    public static float residual(float dx, float dy, float px, float py, float aMin, float aMax) {
        float pp = px * px + py * py;
        float a = pp < 1.0e-12F ? aMin : Math.min(Math.max((dx * px + dy * py) / pp, aMin), aMax);
        float rx = dx - a * px;
        float ry = dy - a * py;
        return (float) Math.sqrt(rx * rx + ry * ry);
    }

    /**
     * Spread / jam / misfire seed: per-session random {@code key} (sent to its client) + {@code roll} = server's count
     * of rolled shots ({@code ShotAck.Batch.rolls}). Client seq FORBIDDEN as index: refused shots skip it for free =>
     * client picks its roll. Refused before the roll => no advance => in-flight predictions off until the ack.
     */
    public static long shotSeed(long key, int roll) {
        return Seeded.mix(key ^ Seeded.mix(roll));
    }

    /** Pellet {@code i}: pattern > 0 => shot line from the gun cone (pellet 0's draw), pellet within the pattern. */
    public static Vec3 pellet(Vec3 dir, float coneDeg, float patternDeg, long seed, int i) {
        return patternDeg > 0 ? spread(spread(dir, coneDeg, seed, 0), patternDeg, Seeded.mix(~seed), i)
                : spread(dir, coneDeg, seed, i);
    }

    /** {@code dir} (unit) turned by up to {@code halfAngleDeg}, uniform over the cone's disc; pellet {@code i}. */
    public static Vec3 spread(Vec3 dir, float halfAngleDeg, long seed, int i) {
        if (halfAngleDeg <= 0) {
            return dir;
        }
        double r = Math.toRadians(halfAngleDeg) * Math.sqrt(Seeded.unit(seed, i, 0));
        double phi = 2 * Math.PI * Seeded.unit(seed, i, 1);
        Vec3 right = Math.abs(dir.y) > 0.999 ? new Vec3(1, 0, 0) : dir.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = right.cross(dir);
        Vec3 off = right.scale(Math.cos(phi)).add(up.scale(Math.sin(phi)));
        return dir.scale(Math.cos(r)).add(off.scale(Math.sin(r))).normalize();
    }

    /**
     * Client clock vs packet arrival (server wall time) since an anchor: lead above {@link #AHEAD} ticks (anchored on a
     * packet a freeze or the network held up) => anchor moved to now against {@link #SLACK}; slack short => refused and
     * the anchor moved one tick later. Lag banked beyond {@link #BANK} ticks is forgotten. Window {@code AHEAD + BANK} =
     * client's free choice of shot time (sway phase). Client tick = 50 ms.
     */
    public static final class ClientClock {
        static final double AHEAD = 5;
        static final double BANK = 10;
        /** Re-anchoring, ticks of lead: at most this banked, refilled per tick (= a client clock 2 % fast for good). */
        static final double SLACK = 40, SLACK_PER_TICK = 0.02;
        /** Client clock counts from 0 at login; cap keeps {@code clientTick + subTick} sub-tick exact as a double. */
        static final long MAX_TICK = Integer.MAX_VALUE;

        private boolean anchored;
        private long c0;
        private long w0;
        private final Budget slack = new Budget();

        public boolean accept(long clientTick, long nowNanos) {
            if (clientTick < 0 || clientTick > MAX_TICK) {
                return false;
            }
            if (!anchored) {
                anchored = true;
                c0 = clientTick;
                w0 = nowNanos;
                return true;
            }
            double lead = (clientTick - c0) - (nowNanos - w0) / NANOS_PER_TICK;
            if (lead > AHEAD) {
                long late = (long) Math.ceil(lead);
                boolean paid = slack.take(nowNanos, SLACK_PER_TICK, SLACK, late);
                c0 += paid ? late : 1;
                return paid;
            }
            if (lead < -BANK) {
                c0 += (long) Math.floor(lead + BANK);
            }
            return true;
        }

        /** Client tick at {@code nowNanos} by the anchor; NaN unanchored. */
        public double tick(long nowNanos) {
            return anchored ? c0 + (nowNanos - w0) / NANOS_PER_TICK : Double.NaN;
        }
    }

    static final double NANOS_PER_TICK = 50_000_000.0;

    /** Token bucket on wall time (server lag never starves it): {@code perTick} tokens per 50 ms, at most {@code cap}. */
    public static final class Budget {
        private double tokens = Double.NaN;
        private long at;

        /** Takes one token; false => empty (nothing taken). Starts full. */
        public boolean take(long nowNanos, double perTick, double cap) {
            return take(nowNanos, perTick, cap, 1);
        }

        /** Takes {@code n} tokens or none. */
        public boolean take(long nowNanos, double perTick, double cap, double n) {
            tokens = Double.isNaN(tokens) ? cap : Math.min(cap, tokens + (nowNanos - at) / NANOS_PER_TICK * perTick);
            at = nowNanos;
            if (tokens < n) {
                return false;
            }
            tokens -= n;
            return true;
        }
    }

    /**
     * Bounds of the client's linear ADS progress. Owner ramps at an unknown constant rate in {@code [slow, fast]}
     * (server lacks WFWeight load): {@link #RATES} ramps over that range follow the intent; band = their hull, widened
     * by {@code jitter} ticks at fast rate (intent vs shot arrival). Intent flicker keeps every ramp near 0.
     */
    public static final class AdsTrack {
        static final int RATES = 3;
        private final float[] p = new float[RATES];

        public void reset() {
            Arrays.fill(p, 0);
        }

        public void tick(boolean target, float fast, float slow) {
            for (int i = 0; i < RATES; i++) {
                float r = slow + (fast - slow) * i / (RATES - 1);
                p[i] = target ? Math.min(p[i] + r, 1) : Math.max(p[i] - r, 0);
            }
        }

        public float lo(int jitter, float fast) {
            float m = p[0];
            for (float v : p) {
                m = Math.min(m, v);
            }
            return Math.max(m - jitter * fast, 0);
        }

        public float hi(int jitter, float fast) {
            float m = p[0];
            for (float v : p) {
                m = Math.max(m, v);
            }
            return Math.min(m + jitter * fast, 1);
        }
    }
}
