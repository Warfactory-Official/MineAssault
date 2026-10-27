package com.wf.mineassault.aim;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.pack.def.GunDef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AimTest {
    static final long SEED = 0x1234_5678_9ABCL;
    /** M4-shaped curve (converted Warzone M4): ramps to 3.95 deg pitch, +-3.16 yaw over 1 s. */
    static final GunDef.Recoil M4 = new GunDef.Recoil(
            List.of(new GunDef.CurveKey(0, 0, 0), new GunDef.CurveKey(0.05F, 0.8F, 0.8F),
                    new GunDef.CurveKey(1, 3.95F, 3.95F)),
            List.of(new GunDef.CurveKey(0, 0, 0), new GunDef.CurveKey(1, -3.16F, 3.16F)),
            0.8F, 0.7F, 0.5F, 0.1F, 0.04F, 8.68F, 0.7F, 0.4F, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, GunDef.Flip.NONE);

    static float maxAbs(AimState s, long seed) {
        float[] o = new float[2];
        float m = 0;
        for (int t = 0; t < 20 * 60; t++) {
            Sway.sway(s, t + 0.37, seed, o);
            m = Math.max(m, Math.max(Math.abs(o[0]), Math.abs(o[1])));
        }
        return m;
    }

    @Test
    void swayIsAPureFunctionOfStateTimeAndSeed() {
        AimState s = new AimState();
        float[] a = new float[2];
        float[] b = new float[2];
        Sway.sway(s, 1234.5, SEED, a);
        Sway.sway(new AimState().set(s), 1234.5, SEED, b);
        assertArrayEquals(a, b);
        Sway.sway(s, 1234.5, SEED + 1, b);
        assertNotEquals(a[0], b[0], "seed moves the phase");
        Sway.sway(s, 1240, SEED, b);
        assertNotEquals(a[0], b[0], "time moves it");
    }

    @Test
    void breathHoldSuppressesBreathingButPreservesPainSway() {
        AimState s = new AimState();
        s.pain = 1;
        s.painAmpDeg = 0.4F;
        float[] actual = new float[2];
        float[] expectedPain = new float[2];
        Sway.sway(s, 123.4, SEED, actual);
        Sway.pain(s.painAmpDeg, 123.4, SEED, expectedPain);
        s.breathSwayScale = 0;
        Sway.sway(s, 123.4, SEED, actual);
        assertArrayEquals(expectedPain, actual, 1e-6F);
    }

    @Test
    void bipodSuppressesAllSwayIncludingPain() {
        AimState s = new AimState();
        s.rest = Rest.BIPOD;
        s.pain = 1;
        s.painAmpDeg = 5;
        float[] actual = new float[2];
        Sway.sway(s, 123.4, SEED, actual);
        assertArrayEquals(new float[]{0, 0}, actual);
        assertEquals(0, Sway.restFactor(Rest.BIPOD));
    }

    @Test
    void swayStaysInsideItsBoundAndShrinksWithAdsPostureRest() {
        AimState s = new AimState();
        float hip = maxAbs(s, SEED);
        assertTrue(hip <= Sway.bound(s) + 1e-4 && hip > Sway.bound(s) * 0.5F, "hip " + hip);
        s.ads = 1;
        float ads = maxAbs(s, SEED);
        assertTrue(ads < hip * 0.8F, "ads " + ads + " hip " + hip);
        s.posture = Posture.KNEEL;
        float kneel = maxAbs(s, SEED);
        s.posture = Posture.PRONE;
        float prone = maxAbs(s, SEED);
        assertTrue(prone < kneel && kneel < ads, prone + " " + kneel + " " + ads);
        s.rest = Rest.BIPOD;
        assertTrue(maxAbs(s, SEED) < prone * 0.2F);
    }

    /** Stamina: braced (RESTED / BIPOD) => amplitude + breath pattern independent of fatigue; unbraced rises. */
    @Test
    void fatigueOnlyUnbraced() {
        float[] a = new float[2];
        float[] b = new float[2];
        for (Rest r : Rest.values()) {
            AimState s = new AimState();
            s.rest = r;
            float rested = Sway.amplitude(s);
            Sway.sway(s, 777.7, SEED, a);
            s.fatigue = 1;
            Sway.sway(s, 777.7, SEED, b);
            if (r == Rest.NONE) {
                assertTrue(Sway.amplitude(s) > rested * 2, "unbraced");
                assertNotEquals(a[0], b[0], "unbraced pattern");
            } else {
                assertEquals(rested, Sway.amplitude(s), r.name());
                assertArrayEquals(a, b, r.name());
            }
        }
    }

    /** Vanilla crouch = KNEEL; AHF postures ignore it; stance factor = posture x rest. */
    @Test
    void crouchReducesLikeKneel() {
        AimState s = new AimState();
        float stand = Sway.amplitude(s);
        s.crouching = true;
        assertEquals(stand * Sway.KNEEL, Sway.amplitude(s), 1e-6);
        assertTrue(maxAbs(s, SEED) < 0.8F * stand);
        s.posture = Posture.PRONE;
        assertEquals(Sway.PRONE, Sway.postureFactor(Posture.PRONE, true));
        assertEquals(Sway.KNEEL, Sway.postureFactor(Posture.KNEEL, true));
        s.rest = Rest.BIPOD;
        assertEquals(Sway.PRONE * Sway.BIPOD, Sway.stanceFactor(s), 1e-6);
        s.posture = Posture.STAND;
        s.crouching = false;
        s.rest = Rest.NONE;
        assertEquals(1, Sway.stanceFactor(s));
        assertEquals(stand, Sway.amplitude(new AimState().set(s)), "set copies crouch");
        s.crouching = true;
        assertEquals(Sway.KNEEL, Sway.stanceFactor(new AimState().set(s)), "set copies crouch");
    }

    @Test
    void loadFatigueAndPainWiden() {
        AimState s = new AimState();
        float base = maxAbs(s, SEED);
        s.load = 1;
        float loaded = maxAbs(s, SEED);
        assertTrue(loaded > base * 1.5F, "load " + loaded + " base " + base);
        s.load = 10;
        assertEquals(Sway.amplitude(s), Sway.HIP_DEG * (1 + Sway.LOAD_GAIN * Sway.LOAD_CAP), 1e-5, "load capped");
        s.load = 0;
        s.fatigue = 1;
        assertTrue(maxAbs(s, SEED) > base * 2);
        s.fatigue = 0;
        s.pain = 1;
        s.painAmpDeg = 2.5F;
        assertTrue(maxAbs(s, SEED) > base + 1.5F);
    }

    @Test
    void curveIsPiecewiseLinearAndHoldsItsEnds() {
        assertEquals(0, Recoil.curve(M4.pitch(), 0.3F, 0));
        assertEquals(0.4F, Recoil.curve(M4.pitch(), 0.3F, 0.025F), 1e-6);
        assertEquals(0.8F + (3.95F - 0.8F) * 0.5F, Recoil.curve(M4.pitch(), 0.3F, 0.525F), 1e-5);
        assertEquals(3.95F, Recoil.curve(M4.pitch(), 0.3F, 5), 1e-6);
        assertEquals(-3.16F + 6.32F * 0.25F, Recoil.curve(M4.yaw(), 0.25F, 9), 1e-5, "u lerps [min, max]");
    }

    @Test
    void kickClimbsLeadsAndSettles() {
        float[] k = new float[2];
        float[] tot = new float[2];
        float[] lead = new float[2];
        Recoil.total(M4, 7, SEED, 1, 1, tot);
        assertEquals(-3.95F, tot[1], 1e-5, "muzzle climb = negative MC pitch");
        for (float t : new float[]{0, 0.02F, 0.3F, 2}) {
            Recoil.kick(M4, 7, SEED, t, 1, 1, k);
            Recoil.lead(M4, 7, SEED, t, 1, 1, lead);
            assertEquals(tot[0], k[0] + lead[0], 1e-5);
            assertEquals(tot[1], k[1] + lead[1], 1e-5);
        }
        assertEquals(0, lead[1], 1e-6, "settled");
        Recoil.total(M4, 8, SEED, 1, 1, k);
        assertNotEquals(tot[0], k[0], "per-shot yaw draw");
        Recoil.total(M4, 7, SEED, 1, 1, k);
        assertArrayEquals(tot, k, "shot draw deterministic");
    }

    /** Single key at t=0: whole kick on the first step (a {@code kick(t) - kick(t - dt)} delta loses it). */
    static final GunDef.Recoil STEP = new GunDef.Recoil(List.of(new GunDef.CurveKey(0, 2, 3)),
            List.of(new GunDef.CurveKey(0, -1, 1)), 1, 1, 1, 1, 10, 8, 0.7F, 0.4F, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, GunDef.Flip.NONE);

    @Test
    void recoilCameraDeliversTheSingleKeyKick() {
        RecoilCamera rc = new RecoilCamera();
        float[] d = new float[2];
        float[] lead = new float[2];
        float[] tot = new float[2];
        rc.shot(STEP, SEED, 1, 1, 1, 1);
        rc.lead(lead);
        Recoil.total(STEP, 0, SEED, 1, 1, tot);
        assertArrayEquals(tot, lead, 1e-6F, "before any step the weapon carries all of it");
        rc.step(STEP, SEED, 1.01F, d);
        assertTrue(tot[1] <= -2, "pitch kick >= 2 deg up");
        assertArrayEquals(tot, d, 1e-6F);
        rc.lead(lead);
        assertArrayEquals(new float[]{0, 0}, lead, 1e-6F);
    }

    @Test
    void recoilCameraPlusLeadIsTotalAtEveryFrame() {
        float[] d = new float[2];
        float[] lead = new float[2];
        float[] tot = new float[2];
        float[] cam = new float[2];
        // M4 curve without recovery; 144 Hz frames over the rising first 0.25 s.
        GunDef.Recoil slow = new GunDef.Recoil(M4.pitch(), M4.yaw(), 0.8F, 0.7F, 0.5F, 0.1F, 100, 0, 0.7F, 0.4F, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, GunDef.Flip.NONE);
        RecoilCamera noRecover = new RecoilCamera();
        noRecover.shot(slow, SEED, 0, 1, 1, 1);
        Recoil.total(slow, 0, SEED, 1, 1, tot);
        for (int f = 1; f <= 36; f++) {
            noRecover.step(slow, SEED, f / 144F, d);
            cam[0] += d[0];
            cam[1] += d[1];
            noRecover.lead(lead);
            assertEquals(tot[0], cam[0] + lead[0], 1e-5, "frame " + f);
            assertEquals(tot[1], cam[1] + lead[1], 1e-5, "frame " + f);
        }
        assertTrue(Math.abs(lead[1]) > 0.1F, "curve still rising at 0.25 s => lead nonzero");
    }

    /** One shot: first lobe peaks at peakPitch, overshoots negative, decays; roll draw within 1 +- jitter x peak. */
    @Test
    void kickSpringPeaksOvershootsAndSettles() {
        RecoilCamera rc = new RecoilCamera();
        rc.shot(M4, SEED, 10, 0.8F, 0.6F, 1);
        float peak = Recoil.peakPitch(M4, 0, SEED, 0.8F);
        float omega = 35, zeta = 0.45F, b = omega * (float) Math.sqrt(1 - zeta * zeta);
        float tPeak = (float) Math.atan2(b, zeta * omega) / b;
        assertEquals(peak, rc.spring(10 + tPeak, omega, zeta, false), 1e-4F);
        assertTrue(rc.spring(10 + tPeak + (float) Math.PI / b, omega, zeta, false) < -0.1F * peak, "overshoot");
        assertEquals(0, rc.spring(11, omega, zeta, false), 1e-3F * peak);
        float roll = rc.spring(10 + tPeak, omega, zeta, true);
        assertTrue(roll >= 0.6F * peak - 1e-4F && roll <= 1.4F * peak + 1e-4F, "roll " + roll);
    }

    @Test
    void visualGainScalesSpringOnly() {
        RecoilCamera a = new RecoilCamera(), b = new RecoilCamera();
        a.shot(M4, SEED, 10, 0.8F, 0.6F, 1);
        b.shot(M4, SEED, 10, 0.8F, 0.6F, 2.5F);
        assertEquals(2.5F * a.spring(10.04F, 35, 0.45F, false), b.spring(10.04F, 35, 0.45F, false), 1e-5F);
        assertEquals(2.5F * a.spring(10.04F, 22, 0.35F, true), b.spring(10.04F, 22, 0.35F, true), 1e-5F);
        float[] la = new float[2], lb = new float[2];
        a.leadAt(M4, SEED, 10.05F, la);
        b.leadAt(M4, SEED, 10.05F, lb);
        assertEquals(la[1], lb[1], 0);
    }

    private static GunDef.Recoil human(GunDef.Human h) {
        return new GunDef.Recoil(M4.pitch(), M4.yaw(), 1, 1, 1, 1, 0, 8, 0.7F, 0.4F, GunDef.Visual.DEFAULT, h, GunDef.Flip.NONE);
    }

    @Test
    void wanderSmoothsYawAndLeavesPitch() {
        GunDef.Recoil w = human(new GunDef.Human(8, 1, 0, 0, 0.6F));
        float[] a = new float[2], b = new float[2], c = new float[2];
        float steps = 0, steps0 = 0;
        for (int i = 0; i < 64; i++) {
            Recoil.total(w, i, SEED, 1, 1, a);
            Recoil.total(w, i + 1, SEED, 1, 1, b);
            Recoil.total(M4, i, SEED, 1, 1, c);
            steps += Math.abs(b[0] - a[0]);
            float[] d = new float[2];
            Recoil.total(M4, i + 1, SEED, 1, 1, d);
            steps0 += Math.abs(d[0] - c[0]);
            assertEquals(c[1], a[1], 0);
        }
        assertTrue(steps < 0.5F * steps0, steps + " vs " + steps0);
    }

    @Test
    void shotScaleCombinesFatigueAndFirstShotRamp() {
        GunDef.Recoil r = human(new GunDef.Human(1, 1, 0.5F, 0.4F, 0.5F));
        assertEquals(1.4F, Recoil.shotScale(r, Rest.NONE, 0, Float.POSITIVE_INFINITY, 0), 1e-6F);
        assertEquals(1, Recoil.shotScale(r, Rest.NONE, 0, 0, 0), 1e-6F);
        assertEquals(1.2F, Recoil.shotScale(r, Rest.NONE, 0, 0.25F, 0), 1e-6F);
        assertEquals(1.5F, Recoil.shotScale(r, Rest.NONE, 1, 0, 0), 1e-6F);
        assertEquals(1, Recoil.shotScale(r, Rest.BIPOD, 1, 0, 0), 1e-6F);
        assertEquals(1, Recoil.shotScale(M4, Rest.NONE, 1, Float.POSITIVE_INFINITY, 0), 1e-6F);
    }

    @Test
    void pullFractionLeavesTheRestOfTheCameraOffset() {
        GunDef.Recoil full = human(new GunDef.Human(1, 1, 0, 0, 0.6F)), half = human(new GunDef.Human(1, 0.5F, 0, 0, 0.6F));
        float[] f = new float[2], h = new float[2];
        float sf = 0, sh = 0;
        for (GunDef.Recoil r : List.of(full, half)) {
            RecoilCamera rc = new RecoilCamera();
            rc.shot(r, SEED, 0, 1, 1, 1);
            float sum = 0;
            for (float t = 0.05F; t < 20; t += 0.05F) {
                rc.step(r, SEED, t, r == full ? f : h);
                sum += (r == full ? f : h)[1];
            }
            if (r == full) sf = sum; else sh = sum;
        }
        float[] total = new float[2];
        Recoil.total(full, 0, SEED, 1, 1, total);
        assertEquals(0, sf, 1e-3F);
        assertEquals(0.5F * total[1], sh, 1e-2F);
    }

    @Test
    void flipLiftsTheWeaponNotTheCamera() {
        GunDef.Recoil plain = human(GunDef.Human.DEFAULT);
        GunDef.Recoil flipped = new GunDef.Recoil(plain.pitch(), plain.yaw(), 1, 1, 1, 1, 0, 8, 0.7F, 0.4F,
                GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, new GunDef.Flip(3, 0.5F, 0.03F, 0.06F));
        float[] a = new float[2], b = new float[2];
        for (float t : new float[]{0, 0.01F, 0.03F, 0.1F, 0.4F}) {
            Recoil.kick(plain, 0, SEED, t, 1, 1, a);
            Recoil.kick(flipped, 0, SEED, t, 1, 1, b);
            assertArrayEquals(a, b, 0);
        }
        Recoil.lead(plain, 0, SEED, 0.03F, 1, 1, a);
        Recoil.lead(flipped, 0, SEED, 0.03F, 1, 1, b);
        assertTrue(b[1] - a[1] < -2.5F && b[1] - a[1] > -3.5F, "peak up at attack: " + (b[1] - a[1]));
        assertTrue(Math.abs(b[0] - a[0]) <= 0.5F + 1e-5F);
        Recoil.lead(plain, 0, SEED, 0.4F, 1, 1, a);
        Recoil.lead(flipped, 0, SEED, 0.4F, 1, 1, b);
        assertEquals(a[1], b[1], 0.01F);
        Recoil.lead(plain, 0, SEED, 0, 1, 1, a);
        Recoil.lead(flipped, 0, SEED, 0, 1, 1, b);
        assertEquals(a[1], b[1], 1e-6F);
    }

    @Test
    void flipAtSumsActiveShotsLikeServerLead() {
        GunDef.Recoil flipped = new GunDef.Recoil(M4.pitch(), M4.yaw(), 1, 1, 1, 1, 0, 8, 0.7F, 0.4F,
                GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, new GunDef.Flip(3, 0.5F, 0.03F, 0.06F));
        RecoilCamera rc = new RecoilCamera();
        rc.shot(flipped, SEED, 1, 1, 1, 1);
        rc.shot(flipped, SEED, 1.05F, 1, 1, 1);
        float[] viaCamera = new float[2], plain = new float[2], expected = new float[2], tmp = new float[2];
        rc.flipAt(flipped, SEED, 1.08F, viaCamera);
        Recoil.flip(flipped, 0, SEED, 0.08F, 1, 1, expected);
        Recoil.flip(flipped, 1, SEED, 0.03F, 1, 1, expected);
        assertArrayEquals(expected, viaCamera, 1e-3F);
    }

    @Test
    void restFactorsComeFromTheDef() {
        GunDef.Recoil r = new GunDef.Recoil(M4.pitch(), M4.yaw(), 1, 1, 1, 1, 0, 0, 0.5F, 0.25F,
                GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, GunDef.Flip.NONE);
        assertEquals(0.25F, Recoil.pitchFactor(r, 0, Posture.STAND, Rest.BIPOD), 1e-6F);
        assertEquals(0.5F, Recoil.yawFactor(r, 0, Posture.STAND, Rest.RESTED), 1e-6F);
        assertEquals(1, Recoil.pitchFactor(r, 0, Posture.STAND, Rest.NONE), 1e-6F);
    }

    @Test
    void sightLeadAtShotTimeMatchesTheServerCurve() {
        RecoilCamera rc = new RecoilCamera();
        rc.shot(M4, SEED, 10, 0.8F, 0.6F, 1);
        float[] actual = new float[2], expected = new float[2], frame = new float[2];
        rc.step(M4, SEED, 10.01F, frame);
        rc.leadAt(M4, SEED, 10.08F, actual);
        Recoil.lead(M4, 0, SEED, 0.08F, 0.8F, 0.6F, expected);
        assertArrayEquals(expected, actual, 1e-5F);
    }

    @Test
    void recoilCameraResetDropsResidualAndRestartsShotIndex() {
        GunDef.Recoil r = new GunDef.Recoil(STEP.pitch(), STEP.yaw(), 1, 1, 1, 1, 0, 8, 0.7F, 0.4F, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT, GunDef.Flip.NONE);
        RecoilCamera rc = new RecoilCamera();
        float[] d = new float[2];
        rc.shot(r, SEED, 0, 1, 1, 1);
        rc.shot(r, SEED, 0, 1, 1, 1);
        rc.step(r, SEED, 0.01F, d);
        rc.reset();
        assertEquals(0, rc.shots());
        rc.shot(r, SEED, 5, 1, 1, 1);
        rc.step(r, SEED, 5.01F, d);
        float[] tot = new float[2];
        Recoil.total(r, 0, SEED, 1, 1, tot);
        float f = Recoil.recovery(r, 0, 0.01F);
        assertEquals(tot[1] * f, d[1], 1e-5, "recovery on this shot only, shot index 0 again");
        assertEquals(tot[0] * f, d[0], 1e-5);
    }

    @Test
    void factorsAndRecovery() {
        assertEquals(0.8F, Recoil.pitchFactor(M4, 1, Posture.STAND, Rest.NONE), 1e-6);
        assertEquals(0.9F * 0.5F, Recoil.pitchFactor(M4, 0.5F, Posture.PRONE, Rest.NONE), 1e-6);
        assertEquals(0.1F, Recoil.yawFactor(M4, 0, Posture.PRONE, Rest.NONE), 1e-6);
        assertEquals(0.7F, Recoil.yawFactor(M4, 0, Posture.KNEEL, Rest.NONE), 1e-6);
        assertEquals(0.7F * 0.4F, Recoil.yawFactor(M4, 0, Posture.KNEEL, Rest.BIPOD), 1e-6, "bipod");
        assertEquals(1, Recoil.recovery(M4, 0, 0.03F), "inside delay");
        assertEquals((float) Math.exp(-8.68 * 0.01), Recoil.recovery(M4, 0, 0.05F), 1e-6, "straddles delay");
        assertEquals((float) Math.exp(-8.68 * 0.05), Recoil.recovery(M4, 1, 0.05F), 1e-6);
    }

    @Test
    void deadzoneMovesWeaponThenCamera() {
        float[] off = new float[2];
        float[] cam = new float[2];
        Deadzone.move(off, 2, 0, 3, cam);
        assertArrayEquals(new float[]{2, 0}, off);
        assertArrayEquals(new float[]{0, 0}, cam);
        Deadzone.move(off, 2, 0, 3, cam);
        assertArrayEquals(new float[]{3, 0}, off);
        assertArrayEquals(new float[]{1, 0}, cam);
        Deadzone.move(off, -1, 0, 3, cam);
        assertArrayEquals(new float[]{2, 0}, off, "back inside: camera still");
        assertArrayEquals(new float[]{0, 0}, cam);
        Deadzone.move(off, 1, 1, 0, cam);
        assertArrayEquals(new float[]{0, 0}, off, "radius 0 = off");
        assertArrayEquals(new float[]{3, 1}, cam, "offset returned to the camera");
        assertEquals(2, Deadzone.radius(4, 2));
        assertEquals(0, Deadzone.radius(4, 0));
    }
}
