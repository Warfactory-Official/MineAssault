package com.wf.mineassault.pack.def;

import com.wf.mineassault.wear.Curve;
import com.wf.mineassault.wear.GunClass;
import com.wf.mineassault.wear.PartRole;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;
import com.wf.wflib.platform.ids.Ids;

/**
 * Resolved gun upkeep: precedence gun {@code maintenance} > family def > class default. {@code family}: family def id,
 * else the gun id (own family); {@code familyName}: family def {@code name}, null => the gun's item name.
 * {@code fragility}: x default wear / moisture rates and cleanliness loss (< 1 tolerant, > 1 fragile).
 * {@code barrelGroup} + {@code calibre} + {@code length}: barrel part key (family-independent). {@code wear}: points per shot; {@code rainRate} /
 * {@code swimRate}: points per second exposed.
 */
public record Maintenance(ResourceLocation family, @Nullable String familyName, GunClass gunClass, float wear,
                          float rainRate, float swimRate, boolean modularBarrel, Map<PartRole, PartSpec> parts,
                          @Nullable ResourceLocation calibre, String length, String barrelGroup, float fragility) {
    public static final float DP = 100, RAIN = 0.004F, SWIM = 0.05F;
    /** Cleanliness lost per shot / per s in rain / per s swimming, x role share x {@link #fragility}. */
    public static final float DIRT_SHOT = 0.0013F, DIRT_RAIN = 0.001F, DIRT_SWIM = 0.05F;
    /** Fouling failure chance by cleanliness: same shape as the dp {@link Curve}. */
    public static final Curve CLEAN = new Curve(0.5F, 0.35F, 2);
    public static final Maintenance NONE = new Maintenance(Ids.withDefaultNamespace("none"), null,
            GunClass.NONE, 0, 0, 0, false, Map.of(), null, "standard", "none", 1);

    public Maintenance {
        parts = Map.copyOf(parts);
    }

    /** {@code dp}: points to 0 condition. {@code swap}: field swap, s. */
    public record PartSpec(float dp, float weight, float swap, Curve curve) {
        public static PartSpec of(PartRole r) {
            return new PartSpec(DP, r.weight, r.swap, Curve.DEFAULT);
        }

        PartSpec with(PartOverride o) {
            return new PartSpec(o.dp() != null ? o.dp() : dp, o.weight() != null ? o.weight() : weight,
                    o.swap() != null ? o.swap() : swap, o.curve() != null ? o.curve() : curve);
        }
    }

    /** Pack {@code maintenance} block; null field => next level. */
    public record Authored(@Nullable GunClass gunClass, @Nullable Float wear, @Nullable Float rainRate,
                           @Nullable Float swimRate, @Nullable Boolean modularBarrel,
                           Map<PartRole, PartOverride> parts, @Nullable String barrelType,
                           @Nullable Float fragility) {
        public static final Authored NONE = new Authored(null, null, null, null, null, Map.of(), null, null);
    }

    public record PartOverride(@Nullable Float dp, @Nullable Float weight, @Nullable Float swap,
                               @Nullable Curve curve) {
    }

    public boolean has(PartRole r) {
        return parts.containsKey(r);
    }

    /** Wear roles in {@link PartRole} order: index space of {@link #weights}. */
    public PartRole[] roles() {
        return parts.keySet().stream().sorted().toArray(PartRole[]::new);
    }

    public float[] weights(PartRole[] roles) {
        float[] w = new float[roles.length];
        for (int i = 0; i < roles.length; i++) {
            w[i] = parts.get(roles[i]).weight();
        }
        return w;
    }

    /** Disposable / guided => none; else by flash, feed, action, operations (PACK_FORMAT maintenance). */
    public static GunClass derive(GunDef g) {
        if (g.disposable() != null || g.guided() != null) {
            return GunClass.NONE;
        }
        boolean internal = g.feed() instanceof GunDef.Feed.Internal;
        if (g.flash() == GunDef.Flash.LAUNCHER) {
            return GunClass.LAUNCHER;
        }
        if (internal && g.action() == GunDef.Action.OPEN && g.flash() == GunDef.Flash.PISTOL) {
            return GunClass.REVOLVER;
        }
        if (g.operations().contains(GunOperation.SLIDE)) {
            return GunClass.PISTOL;
        }
        if (g.action() == GunDef.Action.MANUAL) {
            return g.operations().contains(GunOperation.PUMP) ? GunClass.PUMP_SHOTGUN
                    : internal ? GunClass.BOLT_ACTION : GunClass.BOLT_ACTION_AM;
        }
        return switch (g.flash()) {
            case SHOTGUN -> GunClass.AUTO_SHOTGUN;
            case MG -> g.feed() instanceof GunDef.Feed.Belt ? GunClass.BELT_MG : GunClass.LMG;
            case PISTOL -> GunClass.SMG;
            case SNIPER -> GunClass.SEMI_AM;
            default -> GunClass.RIFLE_GAS;
        };
    }

    /**
     * {@code family}: family def override (null => own family); {@code gun}: gun override. Part overrides only on one
     * level (validator).
     */
    public static Maintenance resolve(GunDef g, ResourceLocation family, @Nullable String familyName,
                                      Authored fam, Authored gun, @Nullable ResourceLocation calibre) {
        GunClass c = gun.gunClass() != null ? gun.gunClass() : fam.gunClass() != null ? fam.gunClass() : derive(g);
        Map<PartRole, PartSpec> parts = new EnumMap<>(PartRole.class);
        for (PartRole r : c.roles) {
            PartSpec s = PartSpec.of(r);
            PartOverride f = fam.parts().get(r), o = gun.parts().get(r);
            parts.put(r, o != null ? s.with(o) : f != null ? s.with(f) : s);
        }
        float frag = pick(gun.fragility(), fam.fragility(), 1F);
        return new Maintenance(family, familyName, c, pick(gun.wear(), fam.wear(), c.wear * frag),
                c == GunClass.NONE ? 0 : pick(gun.rainRate(), fam.rainRate(), RAIN * frag),
                c == GunClass.NONE ? 0 : pick(gun.swimRate(), fam.swimRate(), SWIM * frag),
                gun.modularBarrel() != null ? gun.modularBarrel() : fam.modularBarrel() != null ? fam.modularBarrel()
                        : g.barrel().quickChange(),
                parts, calibre, c.lengthClass(g.barrelMm()), barrelGroup(g, c, gun.barrelType() != null
                ? gun.barrelType() : fam.barrelType()), frag);
    }

    /**
     * Barrel fit group: interface by class, + {@code authored} type, else quick-change type (own handle assembly),
     * launchers per gun (own tube).
     */
    static String barrelGroup(GunDef g, GunClass c, @Nullable String authored) {
        String base = switch (c) {
            case NONE -> "none";
            case PISTOL, PISTOL_GAS -> "pistol";
            case REVOLVER -> "revolver";
            case SMG -> "smg";
            case RIFLE_GAS, RIFLE_BLOWBACK -> "rifle";
            case BOLT_ACTION, BOLT_ACTION_AM -> "bolt";
            case SEMI_AM, SEMI_AM_RECOIL -> "semi_am";
            case PUMP_SHOTGUN -> "pump";
            case AUTO_SHOTGUN -> "shotgun";
            case BELT_MG, BELT_MG_RECOIL, BELT_MG_BLOWBACK, LMG -> "mg";
            case LAUNCHER -> "launcher_" + g.id().getPath();
        };
        if (authored != null) {
            return base + "_" + authored;
        }
        return g.barrel().type().map(t -> base + "_quick_" + t.getPath()).orElse(base);
    }

    private static float pick(@Nullable Float a, @Nullable Float b, float c) {
        return a != null ? a : b != null ? b : c;
    }
}
