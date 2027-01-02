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
    public static final ModConfigSpec.DoubleValue SIGHT_FOCUS;
    public static final ModConfigSpec.DoubleValue ADS_VIGNETTE;
    public static final ModConfigSpec.IntValue GUN_SUPERSAMPLE;
    public static final ModConfigSpec.DoubleValue REAR_BLUR;
    public static final ModConfigSpec.DoubleValue PORT_PRESENTATION;
    public static final ModConfigSpec.BooleanValue THIRD_PERSON_RETICLE;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        LEAN_MODE = b.defineEnum("leanMode", LeanMode.HOLD);
        DEADZONE = b.comment("Aim deadzone radius, degrees; 0 = off. Capped by the server.")
                .defineInRange("deadzoneDeg", 0.0, 0.0, 40.0);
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
        SIGHT_FOCUS = b.comment("Iron sights aimed: front post drawn unlit and lifted, rear sight and receiver dimmed so the eye"
                + " lands on the post; 1 = default, 0 = off.").defineInRange("sightFocus", 1.0, 0.0, 1.0);
        ADS_VIGNETTE = b.comment("Iron sights aimed: screen-edge darkening that makes the sight picture stand out;"
                + " peak opacity, 0 = off.").defineInRange("adsVignette", 0.4, 0.0, 0.9);
        GUN_SUPERSAMPLE = b.comment("First-person gun drawn at this multiple of the screen resolution and averaged down (anti-aliasing"
                + " for thin sights); 1 = off. Cost grows with the square. Not applied with a shader pack.")
                .defineInRange("gunSupersample", 2, 1, 4);
        REAR_BLUR = b.comment("Aiming: blur of the out-of-focus rear iron sight (radius, screen px; needs gunSupersample >= 2) and of the gun"
                + " and sight housing around a fitted sight; 0 = off. Fitted sights: not applied with a shader pack.")
                .defineInRange("rearBlur", 1.5, 0.0, 4.0);
        PORT_PRESENTATION = b.comment("First person: while the action is worked by hand, the gun is brought up and canted so"
                + " its ejection port faces you; 0 = off (default), 1 = full. Not while aiming or firing.")
                .defineInRange("portPresentation", 0.0, 0.0, 1.0);
        THIRD_PERSON_RETICLE = b.comment("Third person (rear view): reticle where the held gun's next shot lands.")
                .define("thirdPersonReticle", true);
        SPEC = b.build();
    }

    private ClientConfig() {
    }
}
