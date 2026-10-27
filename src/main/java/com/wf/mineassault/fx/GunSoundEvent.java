package com.wf.mineassault.fx;

/** Named gun sound events; {@code key} = gun {@code sounds} key binding the event to a sound. */
public enum GunSoundEvent {
    /** Looped while sprinting grounded and not aiming. */
    SPRINT_LOOP("sprintLoop"),
    AIM_IN("aimIn"),
    AIM_OUT("aimOut"),
    /** Magazine fully seated at the reload's commit point, chamber loaded. */
    MAG_SEATED("magSeated"),
    /** Magazine fully seated, chamber still empty ({@code reloadEmpty}). */
    MAG_SEATED_EMPTY("magSeatedEmpty"),
    /** Start of the {@code modeSwitch} step; authored key => the action key plays it, not this event. */
    FIRE_MODE("modeSwitch"),
    /** Gun drawn: heavy gear rustle; only here. */
    GEAR_DRAW("gearDraw"),
    /** Per stride walked grounded, not sprinting or sneaking. */
    GEAR_WALK("gearWalk");

    private final String key;

    GunSoundEvent(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
