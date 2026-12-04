package com.wf.mineassault.aim;

import com.norwood.ahf.stance.Posture;
import com.norwood.ahf.stance.Rest;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.api.CalibreKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Calibration anchors (memory ma-recoil-physics). */
class RecoilPhysicsTest {
    static final RecoilPhysics.Shot M855 = new RecoilPhysics.Shot(0.004F, 940, 0.0017F, CalibreKind.RIFLE);
    static final RecoilPhysics.Shot PS = new RecoilPhysics.Shot(0.0079F, 715, 0.0016F, CalibreKind.RIFLE);

    static GunDef.Physics physics(GunDef.Mechanism m, GunDef.Device d) {
        return new GunDef.Physics(m, d, GunDef.Brace.SHOULDER, null, 1, 1, null, 0, 0);
    }

    /** Muzzle-up deg per sample of one shot. */
    static float[] rise(GunDef.Physics p, RecoilPhysics.Shot s, float mass, RecoilPhysics.Contact c) {
        RecoilPhysics.HumanParams h = RecoilPhysics.human(GunDef.Brace.SHOULDER);
        RecoilPhysics.MechParams m = RecoilPhysics.mechanism(p.mechanism());
        RecoilPhysics.Impulse imp = RecoilPhysics.impulse(p, s, p.device());
        float inertia = h.inertiaRatio() * mass * c.l() * c.l() + h.armInertia();
        float[] th = RecoilPhysics.respond(RecoilPhysics.force(m, imp.rear()), imp, m, c, h, inertia)[0];
        for (int i = 0; i < th.length; i++) {
            th[i] = (float) Math.toDegrees(th[i]);
        }
        return th;
    }

    /** Field shooter's own uncorrected climb share (HEL / R50 data); in game the mouse does that hold instead. */
    static final float FIELD_RESIDUAL = 0.2F;

    /** Vertical spread of a 3-round burst, deg: transients at the shot instants + residual per shot. */
    static float burst3(float[] th, float rpm) {
        float peak = 0;
        for (float v : th) {
            peak = Math.max(peak, v);
        }
        float res = FIELD_RESIDUAL * peak, dt = 60 / rpm;
        float lo = 0, hi = 0;
        for (int n = 1; n < 3; n++) {
            float a = n * res;
            for (int k = 0; k < n; k++) {
                a += th[Math.round((n - k) * dt / RecoilPhysics.DT)];
            }
            lo = Math.min(lo, a);
            hi = Math.max(hi, a);
        }
        return hi - lo;
    }

    @Test
    void m16BurstMatchesHel874() {
        float[] th = rise(physics(GunDef.Mechanism.DIRECT_GAS, GunDef.Device.FLASH_HIDER), M855, 3.4F,
                new RecoilPhysics.Contact(0.054F, 1.0F));
        float mes = burst3(th, 800);
        assertTrue(mes > 0.85F && mes < 1.2F, "17.6 mil standing = 1.01 deg, got " + mes);
    }

    @Test
    void slantCompensatorMatchesAkmField() {
        RecoilPhysics.Contact c = new RecoilPhysics.Contact(0.0475F, 0.9F);
        float akm = burst3(rise(physics(GunDef.Mechanism.LONG_STROKE, GunDef.Device.SLANT_COMP), PS, 3.1F, c), 600);
        float ak47 = burst3(rise(physics(GunDef.Mechanism.LONG_STROKE, GunDef.Device.BARE), PS, 3.1F, c), 600);
        assertEquals(0.84F, akm / ak47, 0.06F, "R50 vertical 64 / 76 cm");
    }

    @Test
    void shiftedPulseHoldsTheMuzzleThroughTheBurst() {
        float[] th = rise(physics(GunDef.Mechanism.SHIFTED_PULSE, GunDef.Device.AK74_BRAKE), PS, 3.85F,
                new RecoilPhysics.Contact(0.05F, 0.75F));
        float peak = 0;
        for (float v : th) {
            peak = Math.max(peak, v);
        }
        assertEquals(0, th[Math.round(60 / 1800F / RecoilPhysics.DT)], 1e-6F, "round 2 @ 1800 rpm leaves before the pulse");
        assertTrue(peak > 0.1F, "pulse still arrives: " + peak);
    }

    @Test
    void brakeOnlyActsOnPostExitGas() {
        RecoilPhysics.Impulse bare = RecoilPhysics.impulse(physics(GunDef.Mechanism.MANUAL, GunDef.Device.BARE), M855,
                GunDef.Device.BARE);
        RecoilPhysics.Impulse brake = RecoilPhysics.impulse(physics(GunDef.Mechanism.MANUAL, GunDef.Device.BARE),
                M855, GunDef.Device.AK74_BRAKE);
        assertEquals((0.004F + 1.75F * 0.0017F) * 940, bare.rear(), 1e-4F);
        assertEquals(bare.rear() - 0.9F * 1.25F * 0.0017F * 940, brake.rear(), 1e-4F);
    }

    static GunDef.Recoil braced(GunDef.Brace b) {
        GunDef.Physics p = new GunDef.Physics(GunDef.Mechanism.SHORT_RECOIL, GunDef.Device.BARE, b, null, 1, 1, null, 0,
                0);
        return new GunDef.Recoil(p, GunDef.Recoil.UNLINKED, 1, GunDef.Recoil.KNEEL, 1, 1, GunDef.Recoil.RESTED,
                GunDef.Recoil.BIPOD, GunDef.Visual.DEFAULT, GunDef.Human.DEFAULT);
    }

    @Test
    void gripOneHandedPistolOnlyMovingAnyBraceStancesQuicker() {
        GunDef.Recoil pistol = braced(GunDef.Brace.PISTOL), rifle = braced(GunDef.Brace.SHOULDER);
        assertEquals(1, Recoil.gripScale(pistol, false, false), 0);
        assertTrue(Recoil.gripScale(pistol, false, true) > 1);
        assertEquals(1, Recoil.gripScale(rifle, false, true), 0, "off hand busy: pistols only");
        assertTrue(Recoil.gripScale(rifle, true, false) > 1);
        float stand = Recoil.gripStretch(rifle, false, false, Posture.STAND,
                Rest.NONE);
        assertEquals(1, stand, 0);
        assertTrue(Recoil.gripStretch(pistol, true, true, Posture.STAND,
                Rest.NONE) > Recoil.gripStretch(pistol, true, false,
                Posture.STAND, Rest.NONE));
        assertTrue(Recoil.gripStretch(rifle, false, false, Posture.PRONE,
                Rest.BIPOD) < Recoil.gripStretch(rifle, false, false,
                Posture.KNEEL, Rest.NONE));
    }
}
