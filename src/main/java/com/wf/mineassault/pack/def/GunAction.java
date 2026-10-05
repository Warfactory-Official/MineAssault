package com.wf.mineassault.pack.def;

/**
 * Animation actions; also sound keys.
 */
public enum GunAction implements Named {
    DRAW("draw"),
    DRAW_EMPTY("drawEmpty"),
    IDLE("idle"),
    IDLE_EMPTY("idleEmpty"),
    FIRE("fire"),
    FIRE_LAST("fireLast"),
    RELOAD_TACTICAL("reloadTactical"),
    RELOAD_EMPTY("reloadEmpty"),
    LOAD_START("loadStart"),
    LOAD_LOOP("loadLoop"),
    LOAD_END("loadEnd"),
    UNLOAD("unload"),
    CYCLE("cycle"),
    MODE_SWITCH("modeSwitch"),
    INSPECT("inspect"),
    INSPECT_EMPTY("inspectEmpty"),
    AIM("aim"),
    SPRINT("sprint"),
    BELT_LINK("beltLink"),
    BIPOD("bipod"),
    TAKEDOWN("takedown"),
    TAKEDOWN_EMPTY("takedownEmpty"),
    RELOAD_QUICK("reloadQuick"),
    FIRE_ADS("fireAds"),
    FIRE_LAST_ADS("fireLastAds"),
    SELECTOR("selector"),
    CHARGE("charge");

    private final String key;

    GunAction(String key) {
        this.key = key;
    }

    @Override
    public String key() {
        return key;
    }
}
