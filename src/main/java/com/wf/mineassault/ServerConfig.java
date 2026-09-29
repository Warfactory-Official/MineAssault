package com.wf.mineassault;

import net.neoforged.neoforge.common.ModConfigSpec;

/** SERVER config: per world, synced to clients on join. */
public final class ServerConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue HIP_CROSSHAIR;
    public static final ModConfigSpec.DoubleValue DEADZONE_CAP;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        HIP_CROSSHAIR = b.comment("Show the spread crosshair while holding a gun at the hip; synced, no client override.")
                .define("hipCrosshair", true);
        DEADZONE_CAP = b.comment("Largest aim deadzone radius a client may use, degrees; 0 disables deadzones.")
                .defineInRange("deadzoneCapDeg", 5.0, 0.0, 30.0);
        SPEC = b.build();
    }

    private ServerConfig() {
    }
}
