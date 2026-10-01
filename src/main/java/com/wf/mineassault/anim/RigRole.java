package com.wf.mineassault.anim;

import java.util.Locale;

public enum RigRole {
    ROOT,

    MUZZLE,
    BREECH,
    EJECT,

    BUTT,
    CHEEK,

    GRIP_RIGHT,
    GRIP_LEFT,

    SIGHT_REAR,
    SIGHT_FRONT,

    MAG_SOCKET,
    LOAD_SOCKET,

    PUMP,
    PUMP_GRAB,

    CHARGING_HANDLE,
    CHARGING_GRAB,

    BOLT,
    SLIDE,

    TRIGGER,
    SELECTOR,

    MOUNT,
    GRAB,
    SIGHT_EYE,
    SIGHT_LENS,
    BELT_FEED,
    BELT_BOX_SOCKET;

    /** Exact glTF {@code extras.mineassaultRole} value; foreign names are normalized by converters. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static RigRole fromKey(String key) {
        for (RigRole role : values()) {
            if (role.key().equals(key)) {
                return role;
            }
        }
        throw new IllegalArgumentException("unknown MineAssault rig role '" + key + "'");
    }
}
