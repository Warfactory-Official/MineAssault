package com.wf.mineassault.gun;

import com.wf.mineassault.pack.Round;
import com.wf.mineassault.pack.def.AttachmentDef.Stat;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.ammo.api.AmmoVariant;
import com.wf.wflib.ammo.api.Calibre;
import com.wf.wflib.ammo.api.CalibreKind;
import com.wf.wflib.round.api.KineticPreset;

/**
 * Muzzle speed vs barrel length, Le Duc {@code v(L) = a L / (b + L)}; {@code factor = v(L) / v(ref)}, catalogue speed
 * = {@code v(ref)} ({@link BarrelTable}). Lengths as quoted, chamber never separated (revolver: barrel only).
 * Revolver x {@code gap}; reference not sealed => / {@code refSeal}. Fitted suppressor (integral: in the gun's data)
 * x (1 + {@link #SUPPRESSED_PISTOL} / {@link #SUPPRESSED_RIFLE}): paired chronograph means, sign varies per load.
 */
public final class BarrelVelocity {
    static final float SUPPRESSED_PISTOL = 0.010F;
    static final float SUPPRESSED_RIFLE = 0.007F;

    private BarrelVelocity() {
    }

    /** {@code v(def barrel) / v(ref)} of {@code rd}'s load from {@code def}; no barrel length => 1. */
    public static float factor(Round rd, GunDef def) {
        return factor(rd.calibre(), rd.variant(), def.barrelMm(), GunLogic.cylinder(def));
    }

    static float factor(Calibre c, AmmoVariant v, float barrelMm, boolean cylinder) {
        BarrelTable.Curve k = barrelMm > 0 ? BarrelTable.curve(c, v) : null;
        if (k == null) {
            return 1;
        }
        float f = barrelMm * (k.b() + k.ref()) / (k.ref() * (k.b() + barrelMm));
        return f * (cylinder ? k.gap() : 1) / k.refSeal();
    }

    /** Blocks/tick: preset x gun {@code velocityFactor} + attachment {@code velocity} x {@link #factor} x suppressor. */
    public static double muzzleSpeed(KineticPreset preset, Round rd, GunDef def, GunState gs) {
        return preset.muzzleSpeed() * Stats.eval(gs, Stat.VELOCITY, def.velocityFactor()) * factor(rd, def)
                * (1 + suppressed(rd.calibre(), gs));
    }

    static float suppressed(Calibre c, GunState gs) {
        if (Durability.suppressor(gs, false) <= 0) {
            return 0;
        }
        return c.kind() == CalibreKind.PISTOL ? SUPPRESSED_PISTOL : c.kind() == CalibreKind.RIFLE ? SUPPRESSED_RIFLE : 0;
    }
}
