package com.wf.mineassault.aim;

import com.wf.ahf.stance.Posture;
import com.wf.ahf.stance.Rest;

/** Sway inputs; every field synced or derivable server-side. Mutable, reused per player. */
public final class AimState {
    /** ADS progress [0, 1], linear (not the viewmodel's smoothstep). */
    public float ads;
    public Posture posture = Posture.STAND;
    public Rest rest = Rest.NONE;
    /** Vanilla crouch (sneak key). */
    public boolean crouching;
    /** Breathing-sway multiplier in [0, 1], smoothly blended during a breath hold; pain sway is separate. */
    public float breathSwayScale = 1;
    /** Current stamina fraction, 1 without WFWeight. */
    public float staminaFraction = 1;
    /** Carried / capacity, >= 0; 0 without WFWeight. */
    public float load;
    /** 1 - stamina fraction, [0, 1]; 0 without WFWeight. */
    public float fatigue;
    /** Exoskeleton sway multiplier; 1 without one. */
    public float exoSway = 1;
    /** Exo-stabilised {@link Sway#gun} of the held gun; 1 without one. */
    public float gun = 1;
    /** Server's ({@code ServerRules}). */
    public SwayTuning tuning = SwayTuning.DEFAULT;
    /** WFMedical pain sway intensity [0, 1]; 0 without WFMedical. */
    public float pain;
    /** WFMedical peak pain sway at intensity 1, degrees. */
    public float painAmpDeg;

    public AimState set(AimState o) {
        ads = o.ads;
        posture = o.posture;
        rest = o.rest;
        crouching = o.crouching;
        breathSwayScale = o.breathSwayScale;
        staminaFraction = o.staminaFraction;
        load = o.load;
        fatigue = o.fatigue;
        pain = o.pain;
        painAmpDeg = o.painAmpDeg;
        exoSway = o.exoSway;
        gun = o.gun;
        tuning = o.tuning;
        return this;
    }
}
