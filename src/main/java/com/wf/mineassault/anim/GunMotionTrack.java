package com.wf.mineassault.anim;

import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.Underbarrel;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.Mechanics;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * One holder's third-person gun motion at hip base: gun steps queued at their start (seconds) -> {@link GunAnimator}
 * samples. Client draw and server rig feed the same steps at the same times. Armed underbarrel change seen in the
 * state => its {@code switchIn} / {@code switchOut} at that sample.
 */
public final class GunMotionTrack {
    private record Pending(GunAction action, float at) {
    }

    public final GunDef def;
    private final GunAnimator anim;
    private final List<Pending> pending = new ArrayList<>();
    @Nullable
    private GunDef armed;
    private float shotAt = Float.NEGATIVE_INFINITY;

    /** Drawn at {@code now}; {@code s}: the held gun's state then. */
    public GunMotionTrack(GunDef def, GunState s, float now) {
        this.def = def;
        anim = new GunAnimator(def);
        armed = armed(s);
        anim.under(armed, now);
        anim.equip(!GunLogic.tactical(def, s), now);
    }

    @Nullable
    private GunDef armed(GunState s) {
        GunDef w = Underbarrel.armed(def, s).def();
        return w == def ? null : w;
    }

    /** Step {@code a} starting at second {@code at}; underbarrel switches follow the state ({@link #sample}). */
    public void play(GunAction a, float at) {
        if (a == GunAction.SWITCH_IN || a == GunAction.SWITCH_OUT) return;
        int i = pending.size();
        while (i > 0 && pending.get(i - 1).at > at) {
            i--;
        }
        pending.add(i, new Pending(a, at));
    }

    /** A shot: the fire overlay (bolt, trigger). */
    public void shot(boolean last, float at) {
        shotAt = at;
        play(GunAnimator.shotAction(last, false), at);
    }

    /** Trigger not replicated => full from the first shot, coasting {@code since} s after the last. */
    static float spin(float since, Mechanics.Trigger.Windup w) {
        return Math.clamp(1 - since / w.spinDown(), 0, 1);
    }

    /** Server {@code GunEvent} {@code a} at {@code at}: shots as {@link #shot}, else {@link #play}. */
    public void event(GunAction a, float at) {
        switch (a) {
            case FIRE, FIRE_LAST, COOK_OFF -> shot(a == GunAction.FIRE_LAST, at);
            default -> play(a, at);
        }
    }

    /** Steps due by {@code now} started; hip base of {@code s}; sample + layers -> {@code out}. */
    public GunAnimator.Sample sample(GunState s, float now, GunAnimator.Sample out) {
        GunDef next = armed(s);
        if (next != armed) {
            if (anim.underMotions()) {
                anim.play(GunAction.SWITCH_OUT, now);
            }
            anim.under(next, now);
            if (anim.underMotions()) {
                anim.play(GunAction.SWITCH_IN, now);
            }
            armed = next;
        }
        while (!pending.isEmpty() && pending.getFirst().at <= now) {
            Pending q = pending.removeFirst();
            anim.play(q.action, q.at);
        }
        anim.base(anim.baseFor(0, !GunLogic.tactical(def, s)), now);
        anim.jammed(s.bolt() == Bolt.JAMMED, now);
        anim.sample(now, 0, out);
        anim.spin(def.mechanics().trigger(s.mode()) instanceof Mechanics.Trigger.Windup w ? spin(now - shotAt, w) : 0);
        anim.layers(0, Math.max(0, def.fireModes().indexOf(s.mode())), 0, false, now, out);
        return out;
    }
}
