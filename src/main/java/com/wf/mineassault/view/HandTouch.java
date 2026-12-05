package com.wf.mineassault.view;

import com.wf.mineassault.pack.RigRole;
import com.wf.mineassault.pack.def.GunAction;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Hand goals pulled off the grips, gun model space ({@link com.wf.mineassault.anim.GunPoser#touch}); side 0 right,
 * 1 left. Right: armed underbarrel's {@code grip_right} by {@link In#hold}, launcher: along its load / unload path by
 * {@link In#reach}. Left, first present: brow (NVG), magnifier being flipped, underbarrel action's grab, PiP sight being
 * touched, host magazine (launcher) / underbarrel {@code grip_left} by hold. Zero allocation.
 */
final class HandTouch {
    /** Lazy goal sources, gun model space; false => absent, {@code out} untouched. */
    interface Points {
        /** Armed underbarrel's {@code role} node, posed. */
        boolean underGrip(RigRole role, Vector3f out);

        /** Armed weapon is a launcher; read only while the underbarrel hold is up. */
        boolean launcherHold();

        /** Host magazine hold point. */
        boolean magHold(Vector3f out);

        /** Launcher right hand goal for {@code action} at {@code fraction} of its step; {@code trigger} = path start. */
        boolean launcherPath(Vector3fc trigger, @Nullable GunAction action, float fraction, Vector3f out);

        /** Underbarrel's {@code grab}, {@code pump_grab} first when {@code pump}. */
        boolean underGrab(boolean pump, Vector3f out);

        /** Touched sight's eye frame origin. */
        boolean sight(Vector3f out);

        void brow(Vector3f out);
    }

    static final class In {
        /** Underbarrel hold, 0 when its motions run on the host animator (theirs instead). */
        float hold;
        /** Underbarrel action reach ({@link com.wf.mineassault.anim.GunAnimator#reach}), 0 => none. */
        float reach, stepFraction;
        @Nullable
        GunAction action;
        /** Underbarrel motions running a clip on the host animator. */
        boolean underClipped;
        float nvg, flip, sightWeight;
        Vector3fc grab;
        boolean grabValid;
    }

    final Vector3f[] at = {new Vector3f(), new Vector3f()};
    final float[] weight = new float[2];
    private final Vector3f path = new Vector3f(), held = new Vector3f();

    void solve(In in, Points p) {
        float hold = in.hold;
        boolean launcher = hold > 0 && p.launcherHold();
        boolean right = hold > 0 && p.underGrip(RigRole.GRIP_RIGHT, at[0]);
        if (launcher && right && in.reach > 0 && p.launcherPath(at[0], in.action, in.stepFraction, path)) {
            at[0].lerp(path, in.reach);
        }
        weight[0] = right ? hold : 0;
        boolean held = hold > 0 && (launcher ? p.magHold(this.held) : p.underGrip(RigRole.GRIP_LEFT, this.held));
        if (in.nvg > 0) {
            p.brow(at[1]);
            weight[1] = in.nvg;
        } else if (in.flip > 0) {
            at[1].set(in.grab);
            weight[1] = in.grabValid ? in.flip : 0;
        } else if (!launcher && in.reach > 0 && !in.underClipped
                && p.underGrab(in.action == GunAction.CYCLE, at[1])) {
            if (held) {
                at[1].set(this.held.lerp(at[1], in.reach));
            }
            weight[1] = held ? hold + (1 - hold) * in.reach : in.reach;
        } else if (in.sightWeight > 0 && p.sight(at[1])) {
            weight[1] = in.sightWeight;
        } else {
            at[1].set(this.held);
            weight[1] = held ? hold : 0;
        }
    }
}
