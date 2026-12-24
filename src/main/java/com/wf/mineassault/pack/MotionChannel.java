package com.wf.mineassault.pack;

/**
 * Stable channels authored by reusable motion assets and bound to a target rig. Part channels: posed = the source
 * part's offset from its rest in weapon axes (translation metres = displacement of the {@link #origin()} point,
 * rotation about it, scale absolute), bound to the target node with {@link #part()} role, rest = the {@link #origin()}
 * frame. {@link #grab()}: contact riding the part (moves with it during retarget; a hand on it while the part
 * moves is pinned to it); grab == origin => carried part, riding that hand until the pin.
 */
public enum MotionChannel {
    WEAPON("weapon", null, null, null),
    HAND_LEFT("hand_left", null, null, null),
    HAND_RIGHT("hand_right", null, null, null),
    /** Elbow bend direction, weapon axes; no target binding (consumed directly by the arm IK, never retargeted onto
     * a node). Unauthored by a motion => its side keeps the static pole. */
    POLE_LEFT("pole_left", null, null, null),
    POLE_RIGHT("pole_right", null, null, null),
    CHARGING_HANDLE("charging_handle", RigRole.CHARGING_HANDLE, RigRole.CHARGING_HANDLE, RigRole.CHARGING_GRAB),
    /** Bolt carrier moving apart from the charging handle (AR: bolt release). */
    BOLT("bolt", RigRole.BOLT, RigRole.BOLT, RigRole.BOLT_GRAB),
    TRIGGER("trigger", RigRole.TRIGGER, RigRole.TRIGGER, null),
    PUMP("pump", RigRole.PUMP, RigRole.PUMP, RigRole.PUMP_GRAB),
    CHAMBER("chamber", RigRole.CHAMBER, RigRole.CHAMBER, RigRole.CHAMBER_GRAB),
    CYLINDER("cylinder", RigRole.CYLINDER, RigRole.CYLINDER, null),
    HAMMER("hammer", RigRole.HAMMER, RigRole.HAMMER, null),
    COVER("cover", RigRole.FEED_COVER, RigRole.FEED_COVER, RigRole.COVER_GRAB),
    SLIDE("slide", RigRole.SLIDE, RigRole.SLIDE, null),
    /** Telescoping stock; motion rest = extended; {@link #optional}. */
    STOCK("stock", RigRole.STOCK, RigRole.STOCK, null),
    /** Quick-change barrel assembly; motion rest = seated; {@link #optional}. */
    BARREL("barrel", RigRole.BARREL, RigRole.BARREL, RigRole.BARREL_GRAB),
    /** Underbarrel folding sight; motion rest = raised. */
    SIGHT("sight", RigRole.SIGHT_FOLD, RigRole.SIGHT_FOLD, null),
    /** Round carried by the loading hand; seated rest at LOAD_SOCKET. */
    ROUND("round", RigRole.HELD_ROUND, RigRole.LOAD_SOCKET, RigRole.LOAD_SOCKET),
    /** Seated / incoming magazine. */
    MAGAZINE("magazine", RigRole.MAG_SOCKET, RigRole.MAG_SOCKET, null),
    /** Outgoing magazine while an incoming one rides {@link #MAGAZINE} (empty reload). */
    MAGAZINE_DROP("magazine_drop", RigRole.MAG_DROP, RigRole.MAG_SOCKET, null),
    MAG_RELEASE("mag_release", RigRole.MAG_RELEASE, RigRole.MAG_RELEASE, RigRole.MAG_RELEASE_GRAB),
    FORWARD_ASSIST("forward_assist", RigRole.FORWARD_ASSIST, RigRole.FORWARD_ASSIST, RigRole.FORWARD_ASSIST_GRAB);

    private final String key;
    private final RigRole part;
    private final RigRole origin;
    private final RigRole grab;

    MotionChannel(String key, RigRole part, RigRole origin, RigRole grab) {
        this.key = key;
        this.part = part;
        this.origin = origin;
        this.grab = grab;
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

    /** Grab contact of a part it does not carry (bolt / handle / pump): target without the role => no pin. */
    public static boolean optionalContact(RigRole role) {
        if (role == RigRole.SELECTOR) return true;
        for (MotionChannel channel : values()) {
            if (channel.grab == role && channel.grab != channel.origin) return true;
        }
        return false;
    }

    /** Hand contact riding this part; null => none. */
    public RigRole grab() {
        return grab;
    }

    /** True => every gun a motion using this channel targets needs a matching {@code mineassaultMotionTarget} node
     * (weapon / hand goals). Part channels bind to an existing semantic role instead; poles bind to no node at all. */
    public boolean requiresTarget() {
        return part == null && this != POLE_LEFT && this != POLE_RIGHT;
    }

    public static MotionChannel fromKey(String key) {
        for (MotionChannel channel : values()) {
            if (channel.key.equals(key)) return channel;
        }
        throw new IllegalArgumentException("unknown MineAssault motion channel '" + key + "'");
    }

    /** Family motion keys it, guns without the part role skip it (fixed stock, fixed barrel). */
    public boolean optional() {
        return this == STOCK || this == BARREL;
    }
}
