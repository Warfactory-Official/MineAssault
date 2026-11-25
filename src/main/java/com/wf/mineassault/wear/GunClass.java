package com.wf.mineassault.wear;

import com.wf.mineassault.pack.def.Named;

import java.util.EnumSet;
import java.util.Set;

import static com.wf.mineassault.wear.PartRole.BARREL;
import static com.wf.mineassault.wear.PartRole.BOLT_GROUP;
import static com.wf.mineassault.wear.PartRole.FIRE_CONTROL;
import static com.wf.mineassault.wear.PartRole.GAS_SYSTEM;
import static com.wf.mineassault.wear.PartRole.SPRING;

/**
 * GUN-PARTS class: wear roles, default {@code wear} (points per shot), barrel length reference for the barrel part's
 * length class, mm. Rifle gas: weights 9, bolt 3 => bolt group below {@link Curve#DEFAULT} {@code ok} after
 * {@code 0.4 * 100 * 9 / 3 / 0.024 = 5000} rounds.
 */
public enum GunClass implements Named {
    NONE("none", 0, 0),
    PISTOL("pistol", 0.024F, 114, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    PISTOL_GAS("pistol_gas", 0.024F, 114, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    REVOLVER("revolver", 0.012F, 114, BARREL, BOLT_GROUP, FIRE_CONTROL),
    SMG("smg", 0.018F, 250, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    RIFLE_GAS("rifle_gas", 0.024F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    RIFLE_BLOWBACK("rifle_blowback", 0.024F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    BOLT_ACTION("bolt_action", 0.02F, 610, BARREL, BOLT_GROUP, FIRE_CONTROL),
    BOLT_ACTION_AM("bolt_action_am", 0.04F, 610, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    SEMI_AM("semi_am", 0.04F, 610, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    SEMI_AM_RECOIL("semi_am_recoil", 0.04F, 610, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    PUMP_SHOTGUN("pump_shotgun", 0.02F, 500, BARREL, BOLT_GROUP, FIRE_CONTROL),
    AUTO_SHOTGUN("auto_shotgun", 0.03F, 500, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    BELT_MG("belt_mg", 0.012F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    BELT_MG_RECOIL("belt_mg_recoil", 0.012F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    BELT_MG_BLOWBACK("belt_mg_blowback", 0.012F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING),
    LMG("lmg", 0.016F, 508, BARREL, BOLT_GROUP, FIRE_CONTROL, SPRING, GAS_SYSTEM),
    LAUNCHER("launcher", 0.05F, 1000, BARREL, FIRE_CONTROL);

    private final String key;
    public final float wear;
    public final float refMm;
    public final Set<PartRole> roles;

    GunClass(String key, float wear, float refMm, PartRole... roles) {
        this.key = key;
        this.wear = wear;
        this.refMm = refMm;
        this.roles = roles.length == 0 ? Set.of() : Set.copyOf(EnumSet.of(roles[0], roles));
    }

    @Override
    public String key() {
        return key;
    }

    /** {@code short} / {@code standard} / {@code long} by {@code barrelMm / refMm}: {@code < 0.75}, {@code > 1.15}. */
    public String lengthClass(float barrelMm) {
        float r = barrelMm <= 0 ? 1 : barrelMm / refMm;
        return r < 0.75F ? "short" : r > 1.15F ? "long" : "standard";
    }
}
