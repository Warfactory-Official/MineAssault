package com.wf.mineassault.gun.client;

import com.wf.mineassault.fire.FireMath;
import com.wf.mineassault.fire.ShotAck;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShotPredictionTest {
    static ShotAck ack(int seq, boolean ok) {
        return new ShotAck(seq, ok, new long[0]);
    }

    @Test
    void sentAdvancesSeqAndUnacked() {
        ShotPrediction p = new ShotPrediction();
        p.sent(3, 10, null);
        p.sent(2, 11, null);
        assertEquals(5, p.seq());
        assertEquals(5, p.unacked());
    }

    @Test
    void shotSeedFollowsRollAndKey() {
        ShotPrediction p = new ShotPrediction();
        assertFalse(p.keyed());
        p.spreadKey(77L);
        assertTrue(p.keyed());
        assertEquals(FireMath.shotSeed(77L, 2), p.shotSeed(2));
        p.sent(2, 0, null);
        assertEquals(FireMath.shotSeed(77L, 3), p.shotSeed(1));
    }

    @Test
    void ackMeasuresRttFromNewestCoveredPacketAndRebasesRoll() {
        ShotPrediction p = new ShotPrediction();
        p.spreadKey(5L);
        p.sent(2, 100, null);
        p.sent(1, 103, null);
        p.ack(new ShotAck.Batch(2, List.of(ack(0, true), ack(1, true))), 107);
        assertEquals(7, p.rttTicks());
        assertEquals(1, p.unacked());
        assertEquals(FireMath.shotSeed(5L, 3), p.shotSeed(0));
        p.ack(new ShotAck.Batch(3, List.of(ack(2, false))), 108);
        assertEquals(5, p.rttTicks());
        assertEquals(0, p.unacked());
        assertEquals(1, p.rejected());
    }

    @Test
    void rttCapped() {
        ShotPrediction p = new ShotPrediction();
        p.sent(1, 0, null);
        p.ack(new ShotAck.Batch(1, List.of(ack(0, true))), 500);
        assertEquals(ShotPrediction.MAX_RTT_TICKS, p.rttTicks());
    }

    @Test
    void ackWithNothingUnackedClearsOverlay() {
        ShotPrediction p = new ShotPrediction();
        p.sent(1, 0, null);
        p.ack(new ShotAck.Batch(1, List.of(ack(0, true))), 4);
        p.replay(null, null, 0, false);
        assertNull(p.pred());
    }

    @Test
    void resetKeepsRejectedAndRtt() {
        ShotPrediction p = new ShotPrediction();
        p.spreadKey(1L);
        p.sent(1, 0, null);
        p.ack(new ShotAck.Batch(1, List.of(ack(0, false))), 6);
        p.reset();
        assertEquals(0, p.seq());
        assertEquals(0, p.unacked());
        assertFalse(p.keyed());
        assertEquals(1, p.rejected());
        assertEquals(6, p.rttTicks());
    }
}
