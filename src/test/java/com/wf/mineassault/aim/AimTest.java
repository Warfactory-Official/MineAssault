package com.wf.mineassault.aim;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.armor.api.exo.ExoStats;
import com.wf.wflib.recoil.api.RecoilProfile;
import com.wf.wflib.sway.api.PainSway;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AimTest {
    static final long SEED = 0x1234_5678_9ABCL;
    /** M4-shaped curve (converted Warzone M4): ramps to 3.95 deg pitch, +-3.16 yaw over 1 s. */
    static final GunDef.Physics PHYSICS = new GunDef.Physics(GunDef.Mechanism.DIRECT_GAS, GunDef.Device.FLASH_HIDER,
            GunDef.Brace.SHOULDER, null, 1, 1, null, 0, 0);
    static final GunDef.Recoil M4 = new GunDef.Recoil(PHYSICS, new RecoilProfile(
            List.of(new RecoilProfile.CurveKey(0, 0, 0), new RecoilProfile.CurveKey(0.05F, 0.8F, 0.8F),
                    new RecoilProfile.CurveKey(1, 3.95F, 3.95F)),
            List.of(new RecoilProfile.CurveKey(0, 0, 0), new RecoilProfile.CurveKey(1, -3.16F, 3.16F)),
            0.04F, 8.68F, 1, 1, RecoilProfile.Flip.NONE, List.of()),
            0.8F, 0.7F, 0.5F, 0.1F, 0.7F, 0.4F, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT);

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
        PainSway.wobble(s.painAmpDeg, 123.4, SEED, expectedPain);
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
    void gunMassAndLengthWiden() {
        SwayTuning t = SwayTuning.DEFAULT;
        assertEquals(1, Sway.gun(t, 1, 0.2F), "pistol");
        assertEquals(1, Sway.gun(t, Sway.GUN_REF_KG, Sway.GUN_REF_LEVER_M), "reference");
        float heavy = Sway.gun(t, 2 * Sway.GUN_REF_KG, Sway.GUN_REF_LEVER_M);
        float longer = Sway.gun(t, Sway.GUN_REF_KG, 2 * Sway.GUN_REF_LEVER_M);
        assertEquals(1 + t.gunMassGain(), heavy, 1e-6);
        assertEquals(1 + t.gunLengthGain(), longer, 1e-6);
        assertEquals(heavy + longer - 1, Sway.gun(t, 2 * Sway.GUN_REF_KG, 2 * Sway.GUN_REF_LEVER_M), 1e-6);
        assertEquals(heavy, Sway.gun(heavy, 1), 1e-6, "no exo");
        assertEquals(heavy, Sway.gun(heavy, 1.5F), 1e-6, "damaged exo");
        assertEquals(Math.sqrt(heavy), Sway.gun(heavy, 1 - (float) ExoStats.MAX_COMP), 1e-6, "full comp");
        float half = Sway.gun(heavy, 1 - (float) ExoStats.MAX_COMP / 2);
        assertTrue(half < heavy && half > Math.sqrt(heavy), "partial");
        AimState s = new AimState();
        float base = Sway.amplitude(s);
        s.gun = heavy;
        assertEquals(base * heavy, Sway.amplitude(s), 1e-6);
        s.tuning = new SwayTuning(2, t.loadGain(), t.fatigueGain(), t.gunMassGain(), t.gunLengthGain());
        assertEquals(2 * base * heavy, Sway.amplitude(s), 1e-6, "scale");
    }

    @Test
    void loadFatigueAndPainWiden() {
        AimState s = new AimState();
        float base = maxAbs(s, SEED);
        s.load = 1;
        float loaded = maxAbs(s, SEED);
        assertTrue(loaded > base * 1.5F, "load " + loaded + " base " + base);
        s.load = 10;
        assertEquals(Sway.amplitude(s), Sway.HIP_DEG * (1 + SwayTuning.DEFAULT.loadGain() * Sway.LOAD_CAP), 1e-5, "load capped");
        s.load = 0;
        s.fatigue = 1;
        assertTrue(maxAbs(s, SEED) > base * 2);
        s.fatigue = 0;
        s.pain = 1;
        s.painAmpDeg = 2.5F;
        assertTrue(maxAbs(s, SEED) > base + 1.5F);
    }

    private static GunDef.Recoil human(GunDef.Human h) {
        return new GunDef.Recoil(PHYSICS, M4.profile(), 1, 1, 1, 1, 0.7F, 0.4F, GunDef.Visual.DEFAULT, h);
    }

    @Test
    void shotScaleCombinesFatigueAndFirstShotRamp() {
        GunDef.Recoil r = human(new GunDef.Human(0.5F, 0.4F, 0.5F));
        assertEquals(1.4F, Recoil.shotScale(r, Rest.NONE, 0, Float.POSITIVE_INFINITY, 0), 1e-6F);
        assertEquals(1, Recoil.shotScale(r, Rest.NONE, 0, 0, 0), 1e-6F);
        assertEquals(1.2F, Recoil.shotScale(r, Rest.NONE, 0, 0.25F, 0), 1e-6F);
        assertEquals(1.5F, Recoil.shotScale(r, Rest.NONE, 1, 0, 0), 1e-6F);
        assertEquals(1, Recoil.shotScale(r, Rest.BIPOD, 1, 0, 0), 1e-6F);
        assertEquals(1 + GunDef.Human.DEFAULT.fatigue(), Recoil.shotScale(M4, Rest.NONE, 1, Float.POSITIVE_INFINITY, 0), 1e-6F);
    }

    @Test
    void restFactorsComeFromTheDef() {
        GunDef.Recoil r = new GunDef.Recoil(PHYSICS, M4.profile(), 1, 1, 1, 1, 0.5F, 0.25F, GunDef.Visual.DEFAULT,
                GunDef.Human.DEFAULT);
        assertEquals(0.25F, Recoil.pitchFactor(r, 0, Posture.STAND, Rest.BIPOD), 1e-6F);
        assertEquals(0.5F, Recoil.yawFactor(r, 0, Posture.STAND, Rest.RESTED), 1e-6F);
        assertEquals(1, Recoil.pitchFactor(r, 0, Posture.STAND, Rest.NONE), 1e-6F);
    }

    @Test
    void factors() {
        assertEquals(0.8F, Recoil.pitchFactor(M4, 1, Posture.STAND, Rest.NONE), 1e-6);
        assertEquals(0.9F * 0.5F * Recoil.PRONE_EXTRA, Recoil.pitchFactor(M4, 0.5F, Posture.PRONE, Rest.NONE), 1e-6);
        assertEquals(0.1F * Recoil.PRONE_EXTRA, Recoil.yawFactor(M4, 0, Posture.PRONE, Rest.NONE), 1e-6);
        assertEquals(0.7F, Recoil.yawFactor(M4, 0, Posture.KNEEL, Rest.NONE), 1e-6);
        assertEquals(0.7F * 0.4F, Recoil.yawFactor(M4, 0, Posture.KNEEL, Rest.BIPOD), 1e-6, "bipod");
    }

    @Test
    void braceNeverShrinksTheViewmodelKick() {
        float b = Recoil.brace(M4, Posture.PRONE, Rest.BIPOD);
        assertEquals(Recoil.PRONE_KICK, b * Recoil.visualGain(b, Posture.PRONE), 1e-6, "prone bipod: standing kick x prone");
        assertEquals(1, Recoil.visualGain(1, Posture.STAND), 1e-6);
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
