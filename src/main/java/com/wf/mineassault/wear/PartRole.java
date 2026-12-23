package com.wf.mineassault.wear;

import com.wf.mineassault.pack.def.Named;

/**
 * Wear roles. {@code weight}: default share of the seeded point pick. {@code swap}: default field swap, s;
 * {@code BARREL} = the barrel change ({@code BarrelSpec.swap}). {@code jams}: low condition => stoppage;
 * {@code TRIGGER_GROUP} => misfire; {@code BARREL} => {@code BarrelSpec.wear} spread + jam. {@code shotFoul} /
 * {@code moistFoul}: share of the per-shot / per-second-wet cleanliness loss.
 */
public enum PartRole implements Named {
    BARREL("barrel", 1, 0, false, 0, 0),
    BOLT_GROUP("bolt_group", 3, 5, true, 1, 0.7F),
    GAS_SYSTEM("gas_system", 2, 6, true, 1.5F, 0.4F),
    TRIGGER_GROUP("trigger_group", 1, 6, false, 0.4F, 1.2F),
    SPRING("spring", 2, 3, true, 0.3F, 0.5F);

    private final String key;
    public final float weight;
    public final float swap;
    public final boolean jams;
    public final float shotFoul;
    public final float moistFoul;

    PartRole(String key, float weight, float swap, boolean jams, float shotFoul, float moistFoul) {
        this.key = key;
        this.weight = weight;
        this.swap = swap;
        this.jams = jams;
        this.shotFoul = shotFoul;
        this.moistFoul = moistFoul;
    }

    @Override
    public String key() {
        return key;
    }
}
