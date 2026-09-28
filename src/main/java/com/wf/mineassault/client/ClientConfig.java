package com.wf.mineassault.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ClientConfig {
    public enum AdsMode {HOLD, TOGGLE}

    public enum LeanMode {HOLD, TOGGLE}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.EnumValue<AdsMode> ADS_MODE;
    public static final ModConfigSpec.EnumValue<LeanMode> LEAN_MODE;
    public static final ModConfigSpec.DoubleValue DEADZONE;
    public static final ModConfigSpec.DoubleValue VIEWMODEL_FOV;
    public static final ModConfigSpec.DoubleValue ADS_VIEWMODEL_FOV;
    public static final ModConfigSpec.IntValue SCOPE_RESOLUTION;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        ADS_MODE = b.defineEnum("adsMode", AdsMode.HOLD);
        LEAN_MODE = b.defineEnum("leanMode", LeanMode.HOLD);
        DEADZONE = b.comment("Aim deadzone radius, degrees; 0 = off. Capped by the server.")
                .defineInRange("deadzoneDeg", 0.0, 0.0, 30.0);
        VIEWMODEL_FOV = b.defineInRange("viewmodelFov", 70.0, 30.0, 110.0);
        ADS_VIEWMODEL_FOV = b.defineInRange("adsViewmodelFov", 55.0, 20.0, 110.0);
        SCOPE_RESOLUTION = b.comment("PiP scope picture, px square.").defineInRange("scopeResolution", 512, 128, 2048);
        SPEC = b.build();
    }

    private ClientConfig() {
    }
}
