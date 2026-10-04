package com.wf.mineassault.anim;

/** Stable channels authored by reusable motion assets and bound to a target rig. */
public enum MotionChannel {
    WEAPON("weapon"),
    HAND_LEFT("hand_left"),
    HAND_RIGHT("hand_right");

    private final String key;

    MotionChannel(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static MotionChannel fromKey(String key) {
        for (MotionChannel channel : values()) {
            if (channel.key.equals(key)) return channel;
        }
        throw new IllegalArgumentException("unknown MineAssault motion channel '" + key + "'");
    }
}
