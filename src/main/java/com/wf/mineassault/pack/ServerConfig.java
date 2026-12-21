package com.wf.mineassault.pack;

import com.wf.mineassault.aim.SwayTuning;
import net.neoforged.neoforge.common.ModConfigSpec;

/** SERVER config: per world, synced to clients on join. */
public final class ServerConfig {
    public static final double DEFAULT_TURN_INERTIA_MULTIPLIER = 1.0;
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue HIP_CROSSHAIR;
    public static final ModConfigSpec.DoubleValue DEADZONE_CAP;
    public static final ModConfigSpec.DoubleValue TURN_INERTIA_MULTIPLIER;
    public static final ModConfigSpec.ConfigValue<String> BREATH_HOLD_TIME;
    public static final ModConfigSpec.ConfigValue<String> BREATH_HOLD_OVERRUN_COOLDOWN;
    public static final ModConfigSpec.DoubleValue BREATH_HOLD_MIN_STAMINA;
    public static final ModConfigSpec.EnumValue<Cycle> CYCLE_ACTION;
    public static final ModConfigSpec.BooleanValue MANUAL_CHARGE;
    public static final ModConfigSpec.DoubleValue FLASHBANG_STUN_SECONDS;
    public static final ModConfigSpec.BooleanValue DURABILITY;
    public static final double DEFAULT_MAG_LOAD_SECONDS = 0.35;
    public static final ModConfigSpec.DoubleValue MAG_LOAD_SECONDS;
    public static final ModConfigSpec.DoubleValue SWAY_SCALE;
    public static final ModConfigSpec.DoubleValue SWAY_LOAD_GAIN;
    public static final ModConfigSpec.DoubleValue SWAY_FATIGUE_GAIN;
    public static final ModConfigSpec.DoubleValue SWAY_GUN_MASS_GAIN;
    public static final ModConfigSpec.DoubleValue SWAY_GUN_LENGTH_GAIN;

    public enum Cycle {AUTOMATIC, MANUAL}

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        HIP_CROSSHAIR = b.comment("Show the spread crosshair while holding a gun at the hip; synced, no client override.")
                .define("hipCrosshair", true);
        DEADZONE_CAP = b.comment("Largest aim deadzone radius a client may use, degrees; 0 disables deadzones.")
                .defineInRange("deadzoneCapDeg", 5.0, 0.0, 40.0);
        TURN_INERTIA_MULTIPLIER = b.comment("Global multiplier for assembled first-person weapon inertia; synced to clients. "
                        + "1.0 preserves baseline; 1.2 raises the inertia tensor by 20%.")
                .defineInRange("turnInertiaMultiplier", DEFAULT_TURN_INERTIA_MULTIPLIER, 0.0, 5.0);
        BREATH_HOLD_TIME = b.comment("Maximum breath-hold duration, suffixed T for ticks or S for seconds; examples: 100T, 3S.")
                .define("breathHoldTime", "2S", value -> BreathHoldTime.valid(value, false));
        BREATH_HOLD_OVERRUN_COOLDOWN = b.comment("Cooldown after the breath-hold limit is reached; suffixed T or S.")
                .define("breathHoldOverrunCooldown", "4S", value -> BreathHoldTime.valid(value, true));
        BREATH_HOLD_MIN_STAMINA = b.comment("Minimum WFWeight stamina fraction required to start or continue a breath hold; ignored without WFWeight.")
                .defineInRange("breathHoldMinStamina", 0.30, 0.0, 1.0);
        CYCLE_ACTION = b.comment("Manual actions (pump, bolt): AUTOMATIC cycles after each shot, MANUAL waits for the cycle key; synced.")
                .defineEnum("cycleAction", Cycle.AUTOMATIC);
        MANUAL_CHARGE = b.comment("Charging handle: ON stops automatic charging after a reload; the cycle key racks it; synced.")
                .define("manualCharge", false);
        FLASHBANG_STUN_SECONDS = b.comment("Seconds a mob that sees an M84 flashbang (mineassault:flashbang warhead) is stunned: "
                        + "no AI, movement or attacks; 0 disables the stun.")
                .defineInRange("flashbangStunSeconds", 5.0, 0.0, 120.0);
        DURABILITY = b.comment("Gun part and suppressor wear: shots, rain, swimming, barrel heat wear, and the jams, misfires "
                        + "and lost suppression it causes; off => none applied and worn parts act new; synced.")
                .define("durability", true);
        MAG_LOAD_SECONDS = b.comment("Seconds to load one round into a magazine by hand (unloading: half); a magazine's "
                        + "own loadSecondsPerRound wins; synced.")
                .defineInRange("magLoadSecondsPerRound", DEFAULT_MAG_LOAD_SECONDS, 0.05, 10.0);
        SwayTuning d = SwayTuning.DEFAULT;
        b.push("sway");
        SWAY_SCALE = b.comment("Global weapon sway multiplier; 0 disables breathing sway (pain and footfall sway stay); synced.")
                .defineInRange("scale", d.scale(), 0.0, 10.0);
        SWAY_LOAD_GAIN = b.comment("Sway gain per unit of carried load (WFWeight carried / capacity, capped at 1.5): "
                        + "x (1 + gain x load); synced.")
                .defineInRange("loadGain", d.loadGain(), 0.0, 10.0);
        SWAY_FATIGUE_GAIN = b.comment("Sway gain from WFWeight stamina loss: x (1 + gain x (1 - stamina)); unbraced aim only; synced.")
                .defineInRange("fatigueGain", d.fatigueGain(), 0.0, 10.0);
        SWAY_GUN_MASS_GAIN = b.comment("Sway gain from loaded gun mass above 4 kg: + gain x (kg / 4 - 1); synced.")
                .defineInRange("gunMassGain", d.gunMassGain(), 0.0, 10.0);
        SWAY_GUN_LENGTH_GAIN = b.comment("Sway gain from gun length above 0.9 m (muzzle to butt, stockless: to grip): "
                        + "+ gain x (m / 0.9 - 1); synced.")
                .defineInRange("gunLengthGain", d.gunLengthGain(), 0.0, 10.0);
        b.pop();
        SPEC = b.build();
    }

    private ServerConfig() {
    }
}
