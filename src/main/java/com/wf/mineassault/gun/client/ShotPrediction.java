package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.fire.ShotAck;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

/**
 * Client shot ledger: seq/roll counters, unacked count, overlay state and RTT estimate. Client thread.
 * {@code pred}: server state with the still-unacked shots consumed again, null => server state is current.
 * Unkeyed (no {@code SpreadKey} yet) => one unspread prediction per shot.
 */
final class ShotPrediction {
    static final int MAX_RTT_TICKS = 40;
    static final int ADOPT_SLACK_TICKS = 2;
    private static final int RING = 64;

    private final int[] sentSeq = new int[RING];
    private final int[] sentTick = new int[RING];
    private int packets;
    private int seq;
    private int roll;
    private long spreadKey;
    private boolean keyed;
    private int unacked;
    private int rejected;
    private int rttTicks = 10;
    @Nullable
    private GunState pred;

    int seq() {
        return seq;
    }

    boolean keyed() {
        return keyed;
    }

    long spreadKey() {
        return spreadKey;
    }

    int unacked() {
        return unacked;
    }

    int rejected() {
        return rejected;
    }

    int rttTicks() {
        return rttTicks;
    }

    @Nullable
    GunState pred() {
        return pred;
    }

    void spreadKey(long key) {
        spreadKey = key;
        keyed = true;
    }

    /** Seed of the {@code k}-th shot of the packet being built. */
    long shotSeed(int k) {
        return FireMath.shotSeed(spreadKey, roll + k);
    }

    /** {@code shots} sent in one packet at client tick {@code tick}; {@code after} => new overlay. */
    void sent(int shots, int tick, GunState after) {
        pred = after;
        int k = packets++ & (RING - 1);
        sentSeq[k] = seq;
        sentTick[k] = tick;
        seq += shots;
        roll += shots;
        unacked += shots;
    }

    /** RTT from the newest packet covered by the batch; rejects counted; counters follow the server's roll. */
    void ack(ShotAck.Batch b, int tick) {
        int last = b.acks().getLast().seq();
        for (int i = 1; i <= Math.min(packets, RING); i++) {
            int k = (packets - i) & (RING - 1);
            if (sentSeq[k] <= last) {
                rttTicks = Math.min(tick - sentTick[k], MAX_RTT_TICKS);
                break;
            }
        }
        for (ShotAck a : b.acks()) {
            if (!a.accepted()) {
                rejected++;
            }
        }
        unacked = Math.max(unacked - b.acks().size(), 0);
        roll = b.rolls() + unacked;
    }

    /**
     * Overlay := {@code server} with the unacked shots replayed (same seeds): the cycle rate reads the temperature.
     * Nothing unacked => no overlay.
     */
    void replay(GunDef def, @Nullable GunState server, long gameTime, boolean durability) {
        if (unacked == 0 || server == null) {
            pred = null;
            return;
        }
        GunState s = server;
        for (int i = 0; i < unacked; i++) {
            Underbarrel.Armed a = Underbarrel.armed(def, s);
            GunLogic.Shot sh = GunLogic.fire(a.def(), a.state(), gameTime,
                    FireMath.shotSeed(spreadKey, roll - unacked + i), durability);
            if (sh == null) {
                break;
            }
            s = a.put(s, sh.after());
        }
        pred = s;
    }

    void dropOverlay() {
        pred = null;
    }

    /** Session end: counters and key cleared; {@code rejected} and the RTT estimate survive. */
    void reset() {
        seq = 0;
        roll = 0;
        keyed = false;
        unacked = 0;
        pred = null;
        packets = 0;
    }
}
