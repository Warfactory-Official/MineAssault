package com.wf.mineassault.attach;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Slot;

/** Bipod attachments ({@code bipod} kind): legs swing about the hinge frame's X axis, feet splayed. */
public final class Bipods {
    /** Legs down, outward splay, deploy time. */
    public static final float DEPLOY_DEG = 90, SPLAY_DEG = 12, SECONDS = 0.5F;

    private Bipods() {
    }

    /** A bipod attachment sits in a top-level slot. */
    public static boolean fitted(GunState s) {
        return Tree.kind(s.attachments(), Slot.BIPOD) != null;
    }

    /** Integrated ({@code bipod}) or fitted. */
    public static boolean has(GunDef def, GunState s) {
        return def.bipod() || fitted(s);
    }

    /** Deploy progress per tick: the gun's {@code bipod} clip, else {@link #SECONDS} when fitted, else instant. */
    public static float step(GunDef def, GunState s) {
        return !def.animations().containsKey(GunAction.BIPOD) && fitted(s)
                ? 1 / (20 * SECONDS) : GunAnimator.bipodStep(def);
    }
}
