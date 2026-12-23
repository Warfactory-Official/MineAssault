package com.wf.mineassault.view;

import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/**
 * Rounds fired off the seated belt per gun serial: highest count seen since it was last (re)loaded - current. Client
 * memory (state holds no history) => unseen shots (relog) are not counted; a part-filled box starts at 0.
 */
final class BeltSpent {
    private record Seen(ResourceLocation mag, int top, int last) {
    }

    private final Map<Long, Seen> seen = new HashMap<>();

    /** {@code loading}: a load / unload action, where a changed count is another belt. */
    int fired(long serial, ResourceLocation mag, int rounds, boolean loading) {
        Seen s = seen.get(serial);
        int top = s == null || !s.mag.equals(mag) || rounds > s.last || loading && rounds != s.last ? rounds : s.top;
        seen.put(serial, new Seen(mag, top, rounds));
        return top - rounds;
    }

    void forget(long serial) {
        seen.remove(serial);
    }
}
