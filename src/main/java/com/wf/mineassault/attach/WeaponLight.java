package com.wf.mineassault.attach;

import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Mount;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;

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
}
