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
    /** {@link #LOAD_START} of a per-round load, chamber empty: first round chambered by hand (action open, round in,
     * action closed), then {@link #LOAD_LOOP} for the rest. */
    LOAD_START_EMPTY("loadStartEmpty"),
    LOAD_LOOP("loadLoop"),
    LOAD_END("loadEnd"),
    UNLOAD("unload"),
    /** {@link #UNLOAD} of a boxed belt fed dry: box off, cover shut; absent => UNLOAD. */
    UNLOAD_EMPTY("unloadEmpty"),
    /** Belt laid on the feed tray after a box goes in; only when the box holds rounds. */
    BELT_FEED("beltFeed"),
    /** {@link #BELT_FEED} after {@link #RELOAD_TACTICAL}: cover already open; absent => BELT_FEED. */
    BELT_FEED_OPEN("beltFeedOpen"),
    /** {@link #BELT_FEED} played backward: belt lifted back out, no magazine swap. */
    BELT_REMOVE("beltRemove"),
    /** Box seated after {@link #RELOAD_TACTICAL}'s own box-out; absent => RELOAD_TACTICAL covers both. */
    MAG_IN_TACTICAL("magInTactical"),
    /** Box seated after {@link #RELOAD_EMPTY}'s own box-out; absent => RELOAD_EMPTY covers both. */
    MAG_IN_EMPTY("magInEmpty"),
    CYCLE("cycle"),
    MODE_SWITCH("modeSwitch"),
    INSPECT("inspect"),
    INSPECT_EMPTY("inspectEmpty"),
    /** Magazine feed, none seated. */
    INSPECT_UNLOADED("inspectUnloaded"),
    /** {@link #INSPECT_UNLOADED}, chamber empty. */
    INSPECT_UNLOADED_EMPTY("inspectUnloadedEmpty"),
    /** Magazine out of the well and back; ammo state unchanged. */
    MAG_CHECK("magCheck"),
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
    CHARGE("charge"),
    UNJAM("unjam"),
    BARREL_CHANGE("barrelChange"),
    /** Gunner's side of a co-op barrel change. */
    BARREL_ASSIST("barrelAssist"),
    /** Event only: chambered round ignited by barrel heat. */
    COOK_OFF("cookOff"),
    /** Underbarrel weapon: host -> it selected; ends on its {@link #IDLE}. */
    SWITCH_IN("switchIn"),
    /** Underbarrel weapon: it -> host selected; starts on its {@link #IDLE}, ends on the host's. */
    SWITCH_OUT("switchOut"),
    /** Field part swap; clipless => base held for the part's {@code swap} time. */
    SERVICE("service"),
    /** Melee thrust from a fitted bayonet. */
    STAB("stab");

    private final String key;

    GunAction(String key) {
        this.key = key;
    }

    @Override
    public String key() {
        return key;
    }
}
