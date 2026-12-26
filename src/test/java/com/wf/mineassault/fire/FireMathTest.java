package com.wf.mineassault.fire;

import com.wf.mineassault.aim.AimState;
import com.wf.mineassault.aim.Sway;
import com.wf.mineassault.aim.SwayTuning;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FireMathTest {
    static final long SEED = 0x5EED_0000_1234L;

    /** 750 rpm = 1.6 ticks; float subTick on the wire still passes; 1 ulp-scale shortfall passes, 0.1 tick fails. */
    @Test
    void cadenceOnClientTicks() {
        double iv = FireMath.interval(750);
        assertEquals(1.6, iv, 1e-12);
        assertTrue(FireMath.cadenceOk(Double.NaN, 5, iv), "first shot");
        double t0 = 100 + (double) 0.3F;
        double t1 = 101 + (double) (float) (0.3 + 1.6 - 1);
        assertTrue(FireMath.cadenceOk(t0, t1, iv), "accumulator spacing through float");
        assertFalse(FireMath.cadenceOk(t0, t0 + 1.5, iv), "0.1 tick early");
        assertTrue(FireMath.cadenceOk(t0, t0 + 1.6 - 1e-6, iv));
        double sixteen = FireMath.interval(20 * 60 * 16);
        assertTrue(FireMath.cadenceOk(0, 1.0 / 16, sixteen), "16 shots per tick allowed at 19200 rpm");
    }

    /** Lead above 5 ticks of wall refused (anchor one tick later per refusal); a stall is banked for at most 10. */
    @Test
    void clientClockBoundedByWallTime() {
        long tick = 50_000_000L;
        FireMath.ClientClock c = new FireMath.ClientClock();
        assertTrue(c.accept(1000, 0));
        assertTrue(c.accept(1005, 0), "5 ahead");
        assertTrue(c.accept(1030, 200 * tick), "client far behind: banked to 10");
        assertTrue(c.accept(1030 + 15, 200 * tick), "10 banked + 5 ahead");
        assertEquals(1030 + 10, c.tick(200 * tick), 1e-6, "bank capped: no slack used");
        assertFalse(c.accept(1030 + 10 + 41, 200 * tick), "past the slack");
        assertEquals(1030 + 11, c.tick(200 * tick), 1e-6, "refusal moves the anchor a tick");
        assertTrue(c.accept(1030 + 10 + 41, 200 * tick), "within the slack");
        assertEquals(1030 + 10 + 41, c.tick(200 * tick), 1e-6, "anchor at the client's clock");
        assertFalse(c.accept(1030 + 10 + 41 + 6, 200 * tick), "slack spent");
        FireMath.ClientClock fresh = new FireMath.ClientClock();
        assertFalse(fresh.accept(-1, 0), "negative");
        assertFalse(fresh.accept(FireMath.ClientClock.MAX_TICK + 1, 0), "anchor past the cap");
        assertTrue(fresh.accept(FireMath.ClientClock.MAX_TICK, 0));
    }

    /** First packet held up {@code late} ticks by a freeze, the rest on time: none refused. */
    @Test
    void lateAnchorRefusesNothing() {
        for (int late : new int[]{10, 20, 40}) {
            FireMath.ClientClock c = new FireMath.ClientClock();
            assertTrue(c.accept(0, late * 50_000_000L));
            for (int t = 1; t < 200; t++) {
                assertTrue(c.accept(t, Math.max(t, late) * 50_000_000L), late + " late, tick " + t);
            }
        }
    }

    @Test
    void fastClientClockIsHeldToTheSlack() {
        FireMath.ClientClock c = new FireMath.ClientClock();
        int accepted = 0;
        for (int t = 0; t < 2000; t++) {
            accepted += c.accept(2 * t, t * 50_000_000L) ? 1 : 0;
        }
        assertTrue(accepted < 200, "2x clock: " + accepted);
    }

    /** Starts full; refills per 50 ms of wall at {@code perTick}, capped. */
    @Test
    void budgetIsATokenBucketOnWallTime() {
        long tick = 50_000_000L;
        FireMath.Budget b = new FireMath.Budget();
        for (int i = 0; i < 3; i++) {
            assertTrue(b.take(0, 0.5, 3), "full at start: " + i);
        }
        assertFalse(b.take(0, 0.5, 3), "empty");
        assertFalse(b.take(tick, 0.5, 3), "half a token after one tick");
        assertTrue(b.take(2 * tick, 0.5, 3), "one token after two");
        assertTrue(b.take(1000 * tick, 0.5, 3));
        assertTrue(b.take(1000 * tick, 0.5, 3));
        assertTrue(b.take(1000 * tick, 0.5, 3));
        assertFalse(b.take(1000 * tick, 0.5, 3), "a long idle refills to the cap only");
    }

    @Test
    void residualPicksTheBestAmplitudeInRange() {
        assertEquals(0, FireMath.residual(2, 0, 1, 0, 1, 3), 1e-6, "a = 2 in range");
        assertEquals(1, FireMath.residual(4, 0, 1, 0, 1, 3), 1e-6, "clamped to aMax");
        assertEquals(0.5F, FireMath.residual(0.5F, 0, 1, 0, 1, 3), 1e-6, "clamped to aMin");
        assertEquals(1, FireMath.residual(2, 1, 1, 0, 0, 3), 1e-6, "orthogonal part stays");
        assertEquals(5, FireMath.residual(3, 4, 0, 0, 0, 3), 1e-6, "zero pattern");
    }

    /** Honest offset = sway at some amplitude in range: residual 0; silent aim 10 deg off: ~10. */
    @Test
    void honestSwayPassesSilentAimFails() {
        AimState s = new AimState();
        s.ads = 0.4F;
        s.load = 0.7F;
        s.fatigue = 0.3F;
        float[] sway = new float[2];
        float[] pat = new float[2];
        for (double t = 0; t < 2000; t += 13.37) {
            Sway.sway(s, t, SEED, sway);
            Sway.pattern(s.fatigue, t, SEED, pat);
            float aMin = Sway.amplitude(1, Sway.postureFactor(s.posture, false), 1, 0, s.fatigue, SwayTuning.DEFAULT);
            float aMax = Sway.amplitude(0, Sway.postureFactor(s.posture, false), 1, Sway.LOAD_CAP, s.fatigue, SwayTuning.DEFAULT);
            assertEquals(0, FireMath.residual(sway[0], sway[1], pat[0], pat[1], aMin, aMax), 1e-4, "t " + t);
            assertTrue(FireMath.residual(sway[0] + 10, sway[1], pat[0], pat[1], aMin, aMax) > 10 - aMax, "t " + t);
        }
    }

    /** Fatigue blends breath, never jumps its phase: sway continuous in fatigue at large clock times. */
    @Test
    void fatigueDoesNotJumpThePhase() {
        float[] a = new float[2];
        float[] b = new float[2];
        double t = 20 * 3600 * 5;
        Sway.pattern(0.30F, t, SEED, a);
        Sway.pattern(0.31F, t, SEED, b);
        assertTrue(Math.abs(a[0] - b[0]) < 0.02F && Math.abs(a[1] - b[1]) < 0.02F, a[0] + " " + b[0]);
    }

    @Test
    void adsTrackBoundsAnUnknownRate() {
        FireMath.AdsTrack a = new FireMath.AdsTrack();
        for (int i = 0; i < 5; i++) {
            a.tick(true, 0.2F, 0.1F);
        }
        assertEquals(0.5F, a.lo(0, 0.2F), 1e-6);
        assertEquals(1, a.hi(0, 0.2F), 1e-6);
        assertEquals(0.1F, a.lo(2, 0.2F), 1e-6, "jitter widens by 2 fast steps");
        a.tick(false, 0.2F, 0.1F);
        assertEquals(0.4F, a.lo(0, 0.2F), 1e-6);
        assertEquals(0.8F, a.hi(0, 0.2F), 1e-6);
    }

    /** Intent toggled every tick: every rate ramp stays near 0, band stays narrow (was [0, 1]). */
    @Test
    void adsFlickerKeepsTheBandNarrow() {
        FireMath.AdsTrack a = new FireMath.AdsTrack();
        for (int i = 0; i < 200; i++) {
            a.tick(i % 2 == 0, 0.25F, 0.1F);
        }
        assertEquals(0, a.lo(0, 0.25F), 1e-6);
        assertTrue(a.hi(0, 0.25F) <= 0.25F + 1e-6, "hi " + a.hi(0, 0.25F));
    }

    @Test
    void spreadStaysInItsConeAndIsSeeded() {
        Vec3 dir = new Vec3(0.3, -0.2, 0.9).normalize();
        double cos = Math.cos(Math.toRadians(2));
        double worst = 1;
        for (int i = 0; i < 500; i++) {
            Vec3 d = FireMath.spread(dir, 2, SEED, i);
            assertEquals(1, d.length(), 1e-9);
            worst = Math.min(worst, d.dot(dir));
        }
        assertTrue(worst >= cos - 1e-9 && worst < Math.cos(Math.toRadians(1.8)), "fills the cone: " + worst);
        assertEquals(FireMath.spread(dir, 2, SEED, 3), FireMath.spread(dir, 2, SEED, 3));
        assertNotEquals(FireMath.spread(dir, 2, SEED, 3), FireMath.spread(dir, 2, SEED, 4), "pellets differ");
        assertEquals(dir, FireMath.spread(dir, 0, SEED, 3));
        assertNotEquals(FireMath.shotSeed(1, 7), FireMath.shotSeed(2, 7), "key keys the seed");
        assertNotEquals(FireMath.shotSeed(1, 7), FireMath.shotSeed(1, 8), "roll keys the seed");
    }

    @Test
    void payloadsRoundTripAndRefuseOversize() {
        FireShot f = new FireShot(41, 1234567, 1234500, List.of(new FireShot.Shot(0.25F, 0.5F, -1.5F,
                0.07F, -0.19F, 0.61F, 0.12F, -0.04F, 2.5F), new FireShot.Shot(0.875F, 0, 0, 0, 0, 0)));
        ByteBuf b = Unpooled.buffer();
        FireShot.CODEC.encode(b, f);
        assertEquals(f, FireShot.CODEC.decode(b));
        ByteBuf big = Unpooled.buffer();
        ByteBufCodecs.VAR_INT.encode(big, 0);
        ByteBufCodecs.VAR_LONG.encode(big, 0L);
        ByteBufCodecs.VAR_LONG.encode(big, 0L);
        ByteBufCodecs.VAR_INT.encode(big, FireShot.MAX_SHOTS + 1);
        assertThrows(DecoderException.class, () -> FireShot.CODEC.decode(big));
        assertFalse(new FireShot.Shot(1, 0, 0, 0, 0, 0).finite(), "subTick 1");
        assertFalse(new FireShot.Shot(0, Float.NaN, 0, 0, 0, 0).finite());
        assertFalse(new FireShot.Shot(0, 0, 0, 0, Float.POSITIVE_INFINITY, 0).finite(), "origin");
        assertFalse(new FireShot.Shot(0, 0, 0, 0, 0, 0, SightDynamics.MAX_DEG + 0.01F, 0, 0).finite(),
                "sight flex cap");
        assertFalse(new FireShot.Shot(0, 0, 0, 0, 0, 0, 0, 0, -1).finite(), "cone");
        ShotAck.Batch a = new ShotAck.Batch(37, List.of(new ShotAck(9, true, new long[]{3, 4}),
                new ShotAck(10, false, new long[0])));
        ByteBuf ab = Unpooled.buffer();
        ShotAck.Batch.CODEC.encode(ab, a);
        ShotAck.Batch back = ShotAck.Batch.CODEC.decode(ab);
        assertEquals(37, back.rolls());
        assertEquals(9, back.acks().get(0).seq());
        assertArrayEquals(new long[]{3, 4}, back.acks().get(0).roundKeys());
        assertEquals(10, back.acks().get(1).seq());
        assertFalse(back.acks().get(1).accepted());
        ByteBuf many = Unpooled.buffer();
        ByteBufCodecs.VAR_INT.encode(many, 0);
        ByteBufCodecs.VAR_INT.encode(many, ShotAck.Batch.MAX_ACKS + 1);
        assertThrows(DecoderException.class, () -> ShotAck.Batch.CODEC.decode(many));
    }

    @Test
    void shotTurnIsShortenedToTheBoundOffsetKept() {
        FireShot.Shot s = new FireShot.Shot(0, 5, -2, 0, 0, 0, 0, 0, 0, 30, 40);
        assertSame(s, s.bounded(50));
        FireShot.Shot b = s.bounded(10);
        assertEquals(6, b.turnYaw(), 1e-4F);
        assertEquals(8, b.turnPitch(), 1e-4F);
        assertEquals(5, b.dYaw(), 0);
        assertFalse(new FireShot.Shot(0, 0, 0, 0, 0, 0, 0, 0, 0, Float.NaN, 0).finite());
    }

    @Test
    void barrelTurnRoundTripsAtAnyPitch() {
        float[] t = new float[2];
        for (float pitch : new float[]{-89, -40, 0, 33, 88}) {
            for (float yaw : new float[]{0, 135, -90}) {
                assertEquals(0, ShotRules.barrel(pitch, yaw, 0, 0).distanceTo(net.minecraft.world.phys.Vec3
                        .directionFromRotation(pitch, yaw).normalize()), 1e-9);
                ShotRules.turn(ShotRules.barrel(pitch, yaw, -32, -10), pitch, yaw, t);
                assertEquals(-32, t[0], 0.02F);
                assertEquals(-10, t[1], 0.02F);
            }
        }
        assertTrue(ShotRules.barrel(0, 0, 10, 0).x < 0, "facing +z, right = -x");
        assertTrue(ShotRules.barrel(0, 0, 0, 10).y > 0);
    }
}
