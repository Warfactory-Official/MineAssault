package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.RigRole;

import java.util.List;

/**
 * A declared mechanical capability used to derive semantic-rig requirements.
 * These entries do not describe timing or animation clips; operation procedures are a later layer.
 */
public enum GunOperation implements Named {
    PUMP("pump", RigRole.PUMP, RigRole.PUMP_GRAB),
    CHARGING_HANDLE("charging_handle", RigRole.CHARGING_HANDLE, RigRole.CHARGING_GRAB),
    BOLT("bolt", RigRole.BOLT),
    BOLT_MANIPULATION("bolt_manipulation", RigRole.BOLT, RigRole.BOLT_GRAB),
    SINGLE_ROUND_LOAD("single_round_load", RigRole.LOAD_SOCKET),
    SLIDE("slide", RigRole.SLIDE),
    TRIGGER("trigger", RigRole.TRIGGER),
    SELECTOR("selector", RigRole.SELECTOR);

    private final String key;
    private final List<RigRole> requiredRoles;

    GunOperation(String key, RigRole... requiredRoles) {
        this.key = key;
        this.requiredRoles = List.of(requiredRoles);
    }

    @Override
    public String key() {
        return key;
    }

    public List<RigRole> requiredRoles() {
        return requiredRoles;
    }
}
