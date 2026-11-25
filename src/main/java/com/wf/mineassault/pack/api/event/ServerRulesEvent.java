package com.wf.mineassault.pack.api.event;

import net.neoforged.bus.api.Event;

/** {@code NeoForge.EVENT_BUS}, client thread: server rules received (login, server config reload). */
public final class ServerRulesEvent extends Event {
    private final boolean hipCrosshair;
    private final float turnInertiaMultiplier;
    private final long breathHoldLimitTicks;
    private final long breathHoldOverrunCooldownTicks;
    private final float breathHoldMinStamina;
    private final boolean autoCycle;
    private final boolean durability;

    public ServerRulesEvent(boolean hipCrosshair, float turnInertiaMultiplier, long breathHoldLimitTicks,
                            long breathHoldOverrunCooldownTicks, float breathHoldMinStamina, boolean autoCycle,
                            boolean durability) {
        this.hipCrosshair = hipCrosshair;
        this.turnInertiaMultiplier = turnInertiaMultiplier;
        this.breathHoldLimitTicks = breathHoldLimitTicks;
        this.breathHoldOverrunCooldownTicks = breathHoldOverrunCooldownTicks;
        this.breathHoldMinStamina = breathHoldMinStamina;
        this.autoCycle = autoCycle;
        this.durability = durability;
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

    /** Server {@code durability}: part / suppressor wear on. */
    public boolean durability() {
        return durability;
    }
}
