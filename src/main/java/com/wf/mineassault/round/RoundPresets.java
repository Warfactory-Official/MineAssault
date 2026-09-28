package com.wf.mineassault.round;

import com.wf.mineassault.pack.def.RoundDef;
import com.wf.wflib.kinetic.KineticPreset;
import com.wf.wflib.warhead.WarheadRegistry;

/**
 * Round def -> WFLib preset under the round's id. Per-gun {@code damageFactor} = launch damage scale. Effect not
 * registered or bad params => {@link IllegalArgumentException}.
 */
public final class RoundPresets {
    private RoundPresets() {
    }

    public static KineticPreset preset(RoundDef r) {
        KineticPreset.Builder b = KineticPreset.builder(r.id(), null,
                        r.explosive() != null ? r.explosive().warhead() : WarheadRegistry.rl("inert"))
                .speed(r.speed() / 20.0)
                .drag(r.drag())
                .quadraticDrag(r.quadraticDrag())
                .gravity(r.gravity() / 400.0)
                .mass(r.projectileMassKg())
                .energyDamage(r.damagePerKJ())
                .caliber(r.caliberMm())
                .blockPen(r.blockPen())
                .noChunkLoading();
        if (r.tracer() >= 0) {
            b.tracer(r.tracer());
        }
        if (r.pierce() != null) {
            b.pierce(r.pierce().dt(), r.pierce().dr());
        }
        if (r.explosive() != null && r.explosive().size() > 0) {
            b.blast(r.explosive().size(), true);
        }
        if (r.motor() != null) {
            b.motor(r.motor().accel() / 400.0, Math.round(r.motor().burn() * 20));
        }
        for (RoundDef.Effect e : r.effects()) {
            b.effect(e.id(), e.on(), e.chance(), e.params());
        }
        return b.build();
    }
}
