package com.wf.mineassault.gun;

import com.wf.wflib.ammo.AmmoCatalogue;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.ammo.api.CaseMaterial;
import com.wf.wflib.ammo.api.Casing;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Published weapon / chop-test figures (memory {@code ma-barrel-velocity}). */
class BarrelVelocityTest {
    @BeforeAll
    static void define() {
        AmmoCatalogue.define();
    }

    private static AmmoVariant load(String id) {
        return AmmoCatalogue.variant(ResourceLocation.fromNamespaceAndPath("wflib", id));
    }

    /** Muzzle speed, m/s, of {@code id} from {@code mm}. */
    private static double v(String id, float mm, boolean cylinder) {
        AmmoVariant l = load(id);
        return l.speed() * BarrelVelocity.factor(AmmoCatalogue.calibre(l.calibre()), l, mm, cylinder);
    }

    private static double v(String id, float mm) {
        return v(id, mm, false);
    }

    private static void near(double want, double got, double fraction, String what) {
        assertEquals(want, got, want * fraction, what);
    }

    @Test
    void sovietWeaponSpecs() {
        near(735, v("5.45x39/ball", 206), 0.02, "AKS-74U");
        near(900, v("5.45x39/ball", 415), 0.01, "AK-74");
        near(960, v("5.45x39/ball", 590), 0.01, "RPK-74");
        near(715, v("7.62x39/ball", 415), 0.01, "AKM");
        near(735, v("7.62x39/ball", 520), 0.01, "SKS");
        near(745, v("7.62x39/ball", 590), 0.01, "RPK");
        near(420, v("7.62x25/ball", 116), 0.03, "TT-33");
        near(488, v("7.62x25/ball", 269), 0.03, "PPSh-41");
        near(825, v("7.62x54r/ball", 605), 0.01, "PK");
        near(830, v("7.62x54r/ap", 620), 0.01, "SVD 7N13");
        near(810, v("7.62x54r/ball", 565), 0.015, "SVDS");
    }

    /** Koll, Soviet Cannon (2009): one figure per load for every service barrel => near flat over 1000-1350 mm. */
    @Test
    void heavyMachineGuns() {
        near(818, v("12.7x108/ap", 1000), 0.001, "DShK B-32");
        near(818, v("12.7x108/ap", 1100), 0.015, "NSV B-32");
        near(990, v("14.5x114/ball", 1350), 0.001, "KPV B-32");
        near(1012 * Math.sqrt(62.4 / 64), v("14.5x114/ball", 1227), 0.02, "PTRD B-32 (62.4 g)");
    }

    /** MAS-38 224 mm 350 m/s, Mle 1935A 109 mm 345 m/s. */
    @Test
    void frenchLongue() {
        near(350, v("7.65x20/ball", 224), 0.01, "MAS-38");
    }

    @Test
    void chopTestRatios() {
        near(853, v("12.7x99/ball", 737), 0.02, ".50 BMG M33 29\"");
        near(777, v("12.7x99/ball", 508), 0.02, ".50 BMG M33 20\"");
        near(809.0 / 948, v("5.56x45/ball", 267) / v("5.56x45/ball", 559), 0.03, "5.56 M855 10.5/22\"");
        near(890.0 / 948, v("5.56x45/ball", 368) / v("5.56x45/ball", 559), 0.02, "5.56 M855 14.5/22\"");
        near(817.0 / 865, v("7.62x51/ball", 419) / v("7.62x51/ball", 559), 0.015, "7.62x51 147 16.5/22\"");
        near(860.0 / 881, v("8.6x70/ball", 610) / v("8.6x70/ball", 686), 0.01, ".338 LM 24/27\"");
        near(270, v("11.43x23/ball", 203), 0.03, ".45 ACP M3");
        near(291.0 / 268, v("11.43x23/ball", 254) / v("11.43x23/ball", 127), 0.02, ".45 ACP 230 FMJ 10/5\"");
    }

    /** 147 gr 9x19 stays subsonic from every barrel to 18" (BBTI max 334 m/s). */
    @Test
    void subsonicStaysSubsonic() {
        for (float mm = 51; mm <= 457; mm += 25) {
            assertTrue(v("9x19/subsonic", mm) < 340, mm + " mm");
            assertTrue(v("7.62x39/subsonic", mm) < 340, mm + " mm");
            assertTrue(v("5.45x39/subsonic", mm) < 340, mm + " mm");
        }
    }

    /** .357 158 gr, 4" vented rating 378 m/s: 6" revolvers 358-393 (BBTI, Lucky Gunner). */
    @Test
    void revolverGap() {
        double six = v("9x33r/ball", 152, true);
        assertTrue(six > 358 && six < 393, "6\" .357 revolver " + six);
        near(378 / 0.959, v("9x33r/ball", 102), 0.01, "sealed 4\" vs vented rating");
    }

    @Test
    void absentLengthAndNonSmallArmsUnaffected() {
        AmmoVariant ball = load("5.56x45/ball");
        Calibre grenade = new Calibre(ResourceLocation.parse("t:g"), "g", CalibreKind.GRENADE, 40, 46, 41, 41, 41, 56,
                10, CaseMaterial.ALUMINIUM, Casing.RIFLE, 0, 64);
        assertEquals(1, BarrelVelocity.factor(AmmoCatalogue.calibre(ball.calibre()), ball, 0, false));
        assertEquals(1, BarrelVelocity.factor(grenade, ball, 300, false));
    }
}
