package com.wf.mineassault.pack.api.event;

import com.wf.mineassault.aim.SwayTuning;
import net.neoforged.bus.api.Event;

/** {@code NeoForge.EVENT_BUS}, client thread: server rules received (login, server config reload). */
public final class ServerRulesEvent extends Event {
    private final boolean hipCrosshair;
    private final float turnInertiaMultiplier;
    private final long breathHoldLimitTicks;
    private final long breathHoldOverrunCooldownTicks;
    private final float breathHoldMinStamina;
    private final boolean autoCycle;
    private final boolean manualCharge;
    private final boolean durability;
    private final float magLoadSeconds;
    private final SwayTuning sway;

    public ServerRulesEvent(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                            long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                            boolean manualCharge, boolean durability, float magLoadSeconds, SwayTuning sway) {
        this.hipCrosshair = hipCrosshair;
        this.turnInertiaMultiplier = turnInertiaMultiplier;
        this.breathHoldLimitTicks = breathHoldLimitTicks;
        this.breathHoldOverrunCooldownTicks = breathHoldOverrunCooldownTicks;
        this.breathHoldMinStamina = breathHoldMinStamina;
        this.autoCycle = autoCycle;
        this.manualCharge = manualCharge;
        this.durability = durability;
        this.magLoadSeconds = magLoadSeconds;
        this.sway = sway;
    }

    public ServerRulesEvent(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                            long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                            boolean durability, float magLoadSeconds, SwayTuning sway) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, false, durability, magLoadSeconds, sway);
    }

    public ServerRulesEvent(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                            long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                            boolean durability, float magLoadSeconds, SwayTuning sway, boolean manualCharge) {
        this(hipCrosshair, turnInertiaMultiplier, breathHoldLimitTicks, breathHoldOverrunCooldownTicks,
                breathHoldMinStamina, autoCycle, manualCharge, durability, magLoadSeconds, sway);
    }

    public boolean hipCrosshair() {
        return hipCrosshair;
    }

    public float turnInertiaMultiplier() {
        return turnInertiaMultiplier;
    }

    public long breathHoldLimitTicks() {
        return breathHoldLimitTicks;
    }

    public long breathHoldOverrunCooldownTicks() {
        return breathHoldOverrunCooldownTicks;
    }

    public float breathHoldMinStamina() {
        return breathHoldMinStamina;
    }

    public boolean autoCycle() {
        return autoCycle;
    }

    /** Server {@code manualCharge}. */
    public boolean manualCharge() {
        return manualCharge;
    }

    /** Server {@code durability}: part / suppressor wear on. */
    public boolean durability() {
        return durability;
    }

    /** Server {@code magLoadSecondsPerRound}. */
    public float magLoadSeconds() {
        return magLoadSeconds;
    }

    /** Server sway coefficients. */
    public SwayTuning sway() {
        return sway;
    }
}
