package com.wf.mineassault.harness;

import com.norwood.ahf.config.AhfConfig;
import com.norwood.ahf.geometry.Obb;
import com.norwood.ahf.lagcomp.EntityHistory;
import com.norwood.ahf.lagcomp.Snapshot;
import com.norwood.ahf.rig.HumanoidRig;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rigging test, server half: per tick, the rig AHF's history recorded for player {@link #target} (what a rewound hit
 * test uses): every rig box x 8 corners x xyz, entity-local, + body yaw. Harness sets {@link #target} ({@code setStatic}).
 */
public final class RigProbe {
    public static final int LIMBS = HumanoidRig.LocalRig.SLOTS.length;
    public static final int FLOATS = LIMBS * 8 * 3 + 1;
    static final int KEEP = 400;
    /** Game tick -> corners + yaw. */
    public static final ConcurrentHashMap<Long, double[]> BY_TICK = new ConcurrentHashMap<>();
    public static final RigProbe PROBE = new RigProbe();

    /** Server half: player name; empty => off. */
    public volatile String target = "";
    /** Client half ({@link RigCheck}): player name; empty => local player. */
    public volatile String checkTarget = "";

    private RigProbe() {
    }

    public static void onServerTick(ServerTickEvent.Post e) {
        String name = RigProbe.PROBE.target;
        if (name.isEmpty()) {
            return;
        }
        ServerPlayer p = e.getServer().getPlayerList().getPlayerByName(name);
        if (p == null) {
            return;
        }
        long tick = p.level().getGameTime();
        Snapshot s = EntityHistory.snapshot(p, tick);
        if (s == null || s.rig() == null) {
            return;
        }
        double[] out = new double[FLOATS];
        corners(s.rig(), out);
        out[FLOATS - 1] = s.bodyYaw();
        BY_TICK.put(tick, out);
        BY_TICK.remove(tick - KEEP);
    }

    /**
     * Local corners of every limb in {@code HumanoidRig.LocalRig.SLOTS} order, box padding removed (= the model cube),
     * corner {@code c} = sign bits along the box axes x, y, z (model +x, +y, +z sides).
     */
    public static void corners(HumanoidRig.LocalRig rig, double[] out) {
        double pad = AhfConfig.limbBoxPadding();
        for (int i = 0; i < LIMBS; i++) {
            Obb o = HumanoidRig.LocalRig.SLOTS[i].get(rig);
            double hx = o.half().x - pad;
            double hy = o.half().y - pad;
            double hz = o.half().z - pad;
            for (int c = 0; c < 8; c++) {
                double sx = (c & 1) == 0 ? -hx : hx;
                double sy = (c & 2) == 0 ? -hy : hy;
                double sz = (c & 4) == 0 ? -hz : hz;
                int k = (i * 8 + c) * 3;
                out[k] = o.center().x + o.axisX().x * sx + o.axisY().x * sy + o.axisZ().x * sz;
                out[k + 1] = o.center().y + o.axisX().y * sx + o.axisY().y * sy + o.axisZ().y * sz;
                out[k + 2] = o.center().z + o.axisX().z * sx + o.axisY().z * sy + o.axisZ().z * sz;
            }
        }
    }

    /** Latest recorded tick for {@link #target} (dedicated server: {@code server.eval}). */
    public static String latest() {
        return at(BY_TICK.keySet().stream().mapToLong(Long::longValue).max().orElse(-1));
    }

    /** Recorded tick {@code best} of {@link #target}, as {@link #latest}. */
    public static String at(long best) {
        double[] v = BY_TICK.get(best);
        if (v == null) {
            return "none";
        }
        StringBuilder b = new StringBuilder("tick=" + best + " yaw=" + String.format(Locale.ROOT, "%.2f", v[FLOATS - 1]));
        for (double d : v) {
            b.append(String.format(Locale.ROOT, " %.4f", d));
        }
        return b.toString();
    }
}
