package com.wf.mineassault.view;

import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.wflib.magazine.api.MagContents;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Internal feed drawn ahead of the server, whose contents arrive a ping after the clip's own: each finished loadLoop has
 * seated its round; a cylinder emptied by its unload stays empty after the clip.
 */
final class FeedLead {
    /** Emptied cylinder kept at most this long past the clip, s: unload refused. */
    static final float HOLD_S = 2;

    private final List<ResourceLocation> seated = new ArrayList<>();
    private long gun;
    /** Rounds at the first loop; -1 => no loop yet. */
    private int base = -1;
    @Nullable
    private ResourceLocation coming;
    @Nullable
    private GunAction last;
    private float lastElapsed;
    /** Clock when the emptying unload ended; NaN => none. */
    private float emptied = Float.NaN;

    /** {@code dumps}: the running unload has thrown the cylinder's rounds out. {@code clock}: s, any origin. */
    GunState step(GunDef def, GunState s, @Nullable GunAction a, float elapsed, boolean dumps, float clock,
                  GunDrawState.Rounds rounds) {
        if (!GunLogic.internalFeed(def)) {
            return s;
        }
        if (gun != s.wear().serial()) {
            reset();
            gun = s.wear().serial();
        }
        boolean loop = a == GunAction.LOAD_LOOP;
        if (!loop && a != GunAction.LOAD_END) {
            base = -1;
            seated.clear();
        } else if (loop && base < 0) {
            base = s.internal().total();
        } else if (last == GunAction.LOAD_LOOP && (!loop || elapsed < lastElapsed) && coming != null) {
            seated.add(coming);
        }
        GunState out = s;
        if (base >= 0) {
            for (int i = Math.max(0, s.internal().total() - base); i < seated.size()
                    && GunLogic.internalFree(def, out) > 0; i++) {
                out = GunLogic.loadInternal(def, out, seated.get(i), 1);
            }
        }
        if (loop && (last != GunAction.LOAD_LOOP || elapsed < lastElapsed)) {
            coming = rounds.next(def, out);
        }
        if (dumps) {
            emptied = clock;
        } else if (a != null || s.internal().isEmpty() || clock - emptied > HOLD_S) {
            emptied = Float.NaN;
        }
        last = a;
        lastElapsed = elapsed;
        return a == null && emptied == emptied ? out.withInternal(MagContents.EMPTY).withSpent(0) : out;
    }

    private void reset() {
        base = -1;
        seated.clear();
        coming = null;
        last = null;
        emptied = Float.NaN;
    }
}
