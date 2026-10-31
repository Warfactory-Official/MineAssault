package com.wf.mineassault.gun;

import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.Round;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.round.api.KineticPreset;

/**
 * Muzzle speed vs barrel length: {@code v(L) ∝ 1 - e^(-L/L0)}; round {@code speed} = {@code v(REF)}. {@code L0} from
 * the calibre's shape: rifle {@code 1.34 caseLength (case / bullet)^2} (powder per bore area; 5.56 -> 170 mm, 7.62x39
 * -> 106, .50 BMG -> 329), pistol {@code 3.1 caseLength} (9x19 -> 59), shotshell {@code 2 caseLength}; other kinds
 * unaffected. Fit (5.56 M855): 10.3" 0.83, 14.5" 0.93 of 20".
 */
public final class BarrelVelocity {
    static final float RIFLE_K = 1.34F;
    static final float PISTOL_K = 3.1F;
    static final float SHOTSHELL_K = 2F;
    /** Barrel a round's {@code speed} is for, mm: rifle 20", pistol 4.5", shotshell 28". */
    static final float RIFLE_REF = 508, PISTOL_REF = 114, SHOTSHELL_REF = 711;

    private BarrelVelocity() {
    }

    /** {@code v(barrelMm) / v(REF)}; {@code barrelMm <= 0} => 1. */
    public static float factor(Calibre c, float barrelMm) {
        if (barrelMm <= 0) {
            return 1;
        }
        float l0, ref;
        switch (c.kind()) {
            case RIFLE -> {
                float r = c.caseMm() / c.bulletMm();
                l0 = RIFLE_K * c.caseLengthMm() * r * r;
                ref = RIFLE_REF;
            }
            case PISTOL -> {
                l0 = PISTOL_K * c.caseLengthMm();
                ref = PISTOL_REF;
            }
            case SHOTSHELL -> {
                l0 = SHOTSHELL_K * c.caseLengthMm();
                ref = SHOTSHELL_REF;
            }
            default -> {
                return 1;
            }
        }
        return (float) (-Math.expm1(-barrelMm / l0) / -Math.expm1(-ref / l0));
    }

    /** Blocks/tick: preset x gun {@code velocityFactor} + attachment {@code velocity} x {@link #factor}. */
    public static double muzzleSpeed(KineticPreset preset, Round rd, GunDef def, GunState gs) {
        return preset.muzzleSpeed() * Stats.eval(gs, Stat.VELOCITY, def.velocityFactor())
                * factor(rd.calibre(), def.barrelMm());
    }
}
