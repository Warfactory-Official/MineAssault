package com.wf.mineassault.gun.client;

import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.core.api.OrderedRegistry;

import java.util.function.Predicate;

/** Client trigger gates of other systems; any false => no shot sent. Client-only: server authority per gate (`guided_lock` => `ServerFire` NO_LOCK). */
public final class FireGates {
    public static final OrderedRegistry<Predicate<GunDef>> GATES = OrderedRegistry.create("mineassault:fire_gates");

    private FireGates() {
    }

    static boolean allow(GunDef def) {
        for (Predicate<GunDef> g : GATES.values()) {
            if (!g.test(def)) {
                return false;
            }
        }
        return true;
    }
}
