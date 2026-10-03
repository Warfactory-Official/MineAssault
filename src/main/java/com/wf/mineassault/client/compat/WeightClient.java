package com.wf.mineassault.client.compat;

import com.warfactory.ultimateweight.v1211.client.UltimateWeightClientState1211;
import com.warfactory.ultimateweight.v1211.network.StaminaUpdatePacket1211;
import com.warfactory.ultimateweight.v1211.network.WeightUpdatePacket1211;
import com.wf.mineassault.aim.AimState;

/** Local player's load + fatigue from WFWeight's client state. Class-loaded only with wfweight present. */
public final class WeightClient {
    private WeightClient() {
    }

    public static void read(AimState s) {
        WeightUpdatePacket1211 w = UltimateWeightClientState1211.latest();
        s.load = w.carryCapacityKg() > 0 ? (float) (w.totalWeightKg() / w.carryCapacityKg()) : 0;
        s.staminaFraction = staminaFraction();
        s.fatigue = 1 - s.staminaFraction;
    }

    public static float staminaFraction() {
        StaminaUpdatePacket1211 stamina = UltimateWeightClientState1211.latestStamina();
        return stamina.staminaEnabled() && stamina.maxStamina() > 0
                ? (float) Math.clamp(stamina.currentStamina() / stamina.maxStamina(), 0, 1) : 1;
    }
}
