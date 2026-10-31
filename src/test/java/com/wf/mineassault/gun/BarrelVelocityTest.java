package com.wf.mineassault.gun;

import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.ammo.api.CaseMaterial;
import com.wf.wflib.ammo.api.Casing;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BarrelVelocityTest {
    static Calibre calibre(CalibreKind kind, float bullet, float caseLen, float caseD) {
        return new Calibre(ResourceLocation.parse("t:c"), "c", kind, bullet, caseLen, caseD, caseD, caseD,
                caseLen + 10, 10, CaseMaterial.BRASS, Casing.RIFLE, 0, 64);
    }

    static final Calibre NATO_556 = calibre(CalibreKind.RIFLE, 5.7F, 44.7F, 9.6F);
    static final Calibre NATO_762 = calibre(CalibreKind.RIFLE, 7.82F, 51.2F, 11.96F);
    static final Calibre M43 = calibre(CalibreKind.RIFLE, 7.92F, 38.6F, 11.35F);
    static final Calibre LUGER = calibre(CalibreKind.PISTOL, 9.01F, 19.15F, 9.96F);

    /** Published chronograph ratios to the reference barrel, +-0.04. */
    @Test
    void matchesPublishedLosses() {
        assertEquals(1, BarrelVelocity.factor(NATO_556, 508), 1e-6);
        assertEquals(0.94, BarrelVelocity.factor(NATO_556, 368), 0.04);   // M4 14.5"
        assertEquals(0.80, BarrelVelocity.factor(NATO_556, 262), 0.04);   // Mk18 10.3"
        assertEquals(0.90, BarrelVelocity.factor(NATO_762, 330), 0.04);   // 13"
        assertEquals(0.96, BarrelVelocity.factor(NATO_762, 406), 0.04);   // 16"
        assertEquals(0.94, BarrelVelocity.factor(M43, 254), 0.04);        // 10" of AK 415 mm ~ 20" ref
        assertEquals(1.15, BarrelVelocity.factor(LUGER, 225), 0.05);      // MP5 vs 4.5" pistol
    }

    @Test
    void absentLengthAndNonSmallArmsUnaffected() {
        assertEquals(1, BarrelVelocity.factor(NATO_556, 0));
        assertEquals(1, BarrelVelocity.factor(calibre(CalibreKind.GRENADE, 40, 46, 41), 300));
    }
}
