package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;
import java.util.Locale;

import java.util.Map;

public final class WeaponLight {
    private WeaponLight() {
    }

    public static boolean fitted(GunDef def, GunState s) {
        return def.parts().flashlight() != null || fitted(s.attachments());
    }

    /** Light on and something to shine. */
    public static boolean shining(GunDef def, GunState s) {
        return s.light() && fitted(def, s);
    }

    private static boolean fitted(Map<Slot, Mount> level) {
        for (Mount m : level.values()) {
            if (m.def().flashlight() != null || fitted(m.children())) {
                return true;
            }
        }
        return false;
    }

    /**
     * What a combined unit (one that is both a laser and a weapon light: the gun, or a fitted attachment) shows. The
     * light key steps through them. Lasers on their own, and weapon lights on their own, are unaffected: a laser is
     * always on, a light follows the key as an on / off switch.
     */
    public enum Mode {
        LASER, FLASHLIGHT, BOTH;

        public static Mode of(GunState s) {
            return !s.light() ? LASER : s.laserOff() ? FLASHLIGHT : BOTH;
        }

        public Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public GunState apply(GunState s) {
            return switch (this) {
                case LASER -> s.withLight(false).withLaserOff(false);
                case FLASHLIGHT -> s.withLight(true).withLaserOff(true);
                case BOTH -> s.withLight(true).withLaserOff(false);
            };
        }

        /** Translation key of the action-bar line. */
        public String key() {
            return "mineassault.light.mode." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** The gun or a fitted attachment is a laser and a weapon light at once. */
    public static boolean combined(GunDef def, GunState s) {
        return def.parts().laser() != null && def.parts().flashlight() != null || combined(s.attachments());
    }

    private static boolean combined(Map<Slot, Mount> level) {
        for (Mount m : level.values()) {
            if (m.def().laser() != null && m.def().flashlight() != null || combined(m.children())) {
                return true;
            }
        }
        return false;
    }

    /** Whether a laser is drawn: always, but a combined unit's laser follows {@link Mode}. */
    public static boolean laserShows(boolean laser, boolean alsoLight, GunState s) {
        return laser && !(alsoLight && s.laserOff());
    }
}
