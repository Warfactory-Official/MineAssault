package com.wf.mineassault.anim;

/**
 * Stable channels authored by reusable motion assets and bound to a target rig. Part channels: posed = the source
 * part's offset from its rest in weapon axes (translation metres = displacement of the {@link #origin()} point,
 * rotation about it, scale absolute), bound to the target node with {@link #part()} role, rest = the {@link #origin()}
 * frame.
 */
public enum MotionChannel {
    WEAPON("weapon", null, null),
    HAND_LEFT("hand_left", null, null),
    HAND_RIGHT("hand_right", null, null),
    CHARGING_HANDLE("charging_handle", RigRole.CHARGING_HANDLE, RigRole.CHARGING_HANDLE),
    /** Bolt carrier moving apart from the charging handle (AR: bolt release). */
    BOLT("bolt", RigRole.BOLT, RigRole.BOLT),
    TRIGGER("trigger", RigRole.TRIGGER, RigRole.TRIGGER),
    PUMP("pump", RigRole.PUMP, RigRole.PUMP),
    CHAMBER("chamber", RigRole.CHAMBER, RigRole.CHAMBER),
    /** Round carried by the loading hand; seated rest at LOAD_SOCKET. */
    ROUND("round", RigRole.HELD_ROUND, RigRole.LOAD_SOCKET),
    /** Seated / incoming magazine. */
    MAGAZINE("magazine", RigRole.MAG_SOCKET, RigRole.MAG_SOCKET),
    /** Outgoing magazine while an incoming one rides {@link #MAGAZINE} (empty reload). */
    MAGAZINE_DROP("magazine_drop", RigRole.MAG_DROP, RigRole.MAG_SOCKET);

    private final String key;
    private final RigRole part;
    private final RigRole origin;

    MotionChannel(String key, RigRole part, RigRole origin) {
        this.key = key;
        this.part = part;
        this.origin = origin;
    }

    public String key() {
        return key;
    }

    /** Target semantic role of a part channel; null => weapon / hand channel ({@code mineassaultMotionTarget}). */
    public RigRole part() {
        return part;
    }

    /** Target role whose frame is the part's rest and rotation centre; null for weapon / hand channels. */
    public RigRole origin() {
        return origin;
    }

    public static MotionChannel fromKey(String key) {
        for (MotionChannel channel : values()) {
            if (channel.key.equals(key)) return channel;
        }
        throw new IllegalArgumentException("unknown MineAssault motion channel '" + key + "'");
    }
}
