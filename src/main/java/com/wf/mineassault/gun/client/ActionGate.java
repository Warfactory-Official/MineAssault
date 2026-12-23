package com.wf.mineassault.gun.client;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunAction;
import org.jetbrains.annotations.Nullable;

/** Which running viewmodel action {@code act} (null => none) still lets a key / trigger / ADS through. */
final class ActionGate {
    private ActionGate() {
    }

    private static boolean idleOrFiring(@Nullable GunAction act) {
        return act == null || GunAnimator.firing(act);
    }

    static boolean inspecting(@Nullable GunAction act) {
        return act == GunAction.INSPECT || act == GunAction.INSPECT_EMPTY || act == GunAction.INSPECT_UNLOADED
                || act == GunAction.INSPECT_UNLOADED_EMPTY || act == GunAction.MAG_CHECK;
    }

    /** Key actions start over: idle, firing, inspect / mag check (interruptible). */
    static boolean keysFree(@Nullable GunAction act) {
        return idleOrFiring(act) || inspecting(act);
    }

    /** Trigger sends shots: {@link #keysFree} + belt link. */
    static boolean triggerFree(@Nullable GunAction act) {
        return keysFree(act) || act == GunAction.BELT_LINK;
    }

    /** ADS held: idle, firing, cycle, charge, mode switch. */
    static boolean adsFree(@Nullable GunAction act) {
        return idleOrFiring(act) || act == GunAction.CYCLE || act == GunAction.CHARGE || act == GunAction.MODE_SWITCH;
    }
}
