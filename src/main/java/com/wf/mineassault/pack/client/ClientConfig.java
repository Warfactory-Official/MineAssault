package com.wf.mineassault.pack.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ClientConfig {
    public enum LeanMode {HOLD, TOGGLE}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.EnumValue<LeanMode> LEAN_MODE;
    public static final ModConfigSpec.DoubleValue DEADZONE;
    public static final ModConfigSpec.IntValue SCOPE_RESOLUTION;
    public static final ModConfigSpec.DoubleValue ADS_REFERENCE_FOV;
    public static final ModConfigSpec.BooleanValue DEBUG_NODES;
    public static final ModConfigSpec.BooleanValue FLASHLIGHT_FLARE;
    public static final ModConfigSpec.DoubleValue FLASHLIGHT_FLARE_STRENGTH;
    public static final ModConfigSpec.DoubleValue FLASHLIGHT_SPILL;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        LEAN_MODE = b.defineEnum("leanMode", LeanMode.HOLD);
        DEADZONE = b.comment("Aim deadzone radius, degrees; 0 = off. Capped by the server.")
                .defineInRange("deadzoneDeg", 0.0, 15.0, 30.0);
        SCOPE_RESOLUTION = b.comment("PiP scope picture cap, px square; picture follows the lens size on screen.")
                .defineInRange("scopeResolutionCap", 2048, 128, 4096);
        ADS_REFERENCE_FOV = b.comment("Aiming down sights: FOV above this is aimed as at this FOV (sight size fixed),"
                + " degrees.").defineInRange("adsReferenceFovDeg", 80.0, 30.0, 110.0);
        DEBUG_NODES = b.comment("Draw every first-person gun, attachment and magazine node point. Anchor names and"
                + " the hip pivot are labelled; for authoring and pose debugging only.").define("debugNodes", false);
        FLASHLIGHT_FLARE = b.comment("Glare, halo and streaks on a weapon light shining at you.")
                .define("flashlightFlare", true);
        FLASHLIGHT_FLARE_STRENGTH = b.comment("Flashlight flare brightness and size; 1 = default, 0 = none.")
                .defineInRange("flashlightFlareStrength", 1.0, 0.0, 2.0);
        FLASHLIGHT_SPILL = b.comment("Weapon light spill: the wide, dim light around the focused beam; 1 = default, 0 = beam only.")
                .defineInRange("flashlightSpill", 1.0, 0.0, 3.0);
        SPEC = b.build();
    }

    private ClientConfig() {
    }
}
