package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.def.GunAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionGateTest {
    @Test
    void idleAndInspectOpenKeys() {
        assertTrue(ActionGate.keysFree(null));
        assertTrue(ActionGate.keysFree(GunAction.INSPECT_UNLOADED_EMPTY));
        assertFalse(ActionGate.keysFree(GunAction.RELOAD_TACTICAL));
        assertFalse(ActionGate.keysFree(GunAction.BELT_LINK));
        assertFalse(ActionGate.keysFree(GunAction.CYCLE));
    }

    @Test
    void magCheckGatesAsInspect() {
        assertTrue(ActionGate.keysFree(GunAction.MAG_CHECK));
        assertTrue(ActionGate.triggerFree(GunAction.MAG_CHECK));
        assertFalse(ActionGate.adsFree(GunAction.MAG_CHECK));
    }

    @Test
    void triggerAddsBeltLinkOnly() {
        assertTrue(ActionGate.triggerFree(GunAction.BELT_LINK));
        assertTrue(ActionGate.triggerFree(GunAction.INSPECT));
        assertFalse(ActionGate.triggerFree(GunAction.CYCLE));
        assertFalse(ActionGate.triggerFree(GunAction.MODE_SWITCH));
    }

    @Test
    void adsAddsCycleAndModeSwitchButNotInspect() {
        assertTrue(ActionGate.adsFree(null));
        assertTrue(ActionGate.adsFree(GunAction.CYCLE));
        assertTrue(ActionGate.adsFree(GunAction.MODE_SWITCH));
        assertFalse(ActionGate.adsFree(GunAction.INSPECT));
        assertFalse(ActionGate.adsFree(GunAction.BELT_LINK));
    }
}
