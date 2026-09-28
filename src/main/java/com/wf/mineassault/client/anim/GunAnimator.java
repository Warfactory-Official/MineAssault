package com.wf.mineassault.client.anim;

import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * First-person animation state of one held gun; pure over the def and a clock in seconds.
 * Base = idle / idleEmpty / sprint / aim (scrubbed by ADS) / bipod (scrubbed); one-shot action sequences over it.
 * Every switch crossfades from the frozen outgoing pose ({@link Sample#weight} of the incoming one).
 */
public final class GunAnimator {
    public static final float FADE_S = 0.15F;
    public static final float FIRE_FADE_S = 0.03F;

    public enum Base {IDLE, IDLE_EMPTY, SPRINT, AIM, BIPOD}

    /** {@code clip == null} => rest pose. */
    public static final class Sample {
        @Nullable
        public String clip;
        public float time;
        @Nullable
        public String fromClip;
        public float fromTime;
        /** Weight of {@code clip} against {@code fromClip}; 1 => no blend. */
        public float weight = 1;
        @Nullable
        public GunAction action;
    }

    /** {@code segs == null}: no clip, base pose shown for {@code duration}. */
    private record Step(GunAction action, @Nullable List<GunDef.Segment> segs, float duration) {
    }

    private final GunDef def;
    private final List<Step> steps = new ArrayList<>();
    private float actionStart;
    private float actionEnd;
    private Base base = Base.IDLE;
    private float baseStart;
    private boolean fading;
    @Nullable
    private String fadeClip;
    private float fadeTime;
    private float fadeStart;
    private float fadeLen;
    private final Sample scratch = new Sample();
    private float adsHint;
    private float bipodHint;

    public static boolean reloading(GunAction a) {
        return switch (a) {
            case RELOAD_TACTICAL, RELOAD_EMPTY, LOAD_START, LOAD_LOOP, LOAD_END, UNLOAD, BELT_LINK -> true;
            default -> false;
        };
    }

    /** Magazine node drawn: seated, or a reload clip carrying one. */
    public static boolean showsMag(boolean seated, @Nullable GunAction action) {
        return seated || action != null && reloading(action);
    }

    public GunAnimator(GunDef def) {
        this.def = def;
    }

    public GunDef def() {
        return def;
    }

    /** Equip: draw / drawEmpty, no fade in. */
    public void equip(boolean empty, float now) {
        steps.clear();
        fading = false;
        base = empty ? Base.IDLE_EMPTY : Base.IDLE;
        baseStart = now;
        GunAction a = pick(empty ? GunAction.DRAW_EMPTY : GunAction.DRAW, GunAction.DRAW);
        if (a != null) {
            steps.add(step(a));
            actionStart = now;
            actionEnd = now + steps.getFirst().duration;
        }
    }

    /** One-shot action with PACK_FORMAT fallbacks; no clip anywhere in the chain => base held for the fallback time. */
    public void play(GunAction a, float now) {
        GunAction chosen = switch (a) {
            case FIRE_LAST -> pick(GunAction.FIRE_LAST, GunAction.FIRE);
            case RELOAD_EMPTY -> pick(GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL);
            case INSPECT_EMPTY -> pick(GunAction.INSPECT_EMPTY, GunAction.INSPECT);
            case DRAW_EMPTY -> pick(GunAction.DRAW_EMPTY, GunAction.DRAW);
            case IDLE_EMPTY -> pick(GunAction.IDLE_EMPTY, GunAction.IDLE);
            default -> a;
        };
        start(now, a == GunAction.FIRE || a == GunAction.FIRE_LAST ? FIRE_FADE_S : FADE_S);
        steps.add(step(chosen == null ? a : chosen));
        actionEnd = now + steps.getFirst().duration;
    }

    /**
     * Internal feed / magazine into an empty gun: loadStart, loadLoop x {@code loops}, loadEnd. Timing = server
     * {@code GunActions}: authored loadStart => absent phases take 0 s; nothing authored => fallbacks.
     */
    public void load(int loops, float now) {
        start(now, FADE_S);
        boolean authored = def.animations().containsKey(GunAction.LOAD_START);
        addLoad(GunAction.LOAD_START, authored);
        for (int i = 0; i < loops; i++) {
            addLoad(GunAction.LOAD_LOOP, authored);
        }
        addLoad(GunAction.LOAD_END, authored);
        float d = 0;
        for (Step s : steps) {
            d += s.duration;
        }
        actionEnd = now + d;
    }

    private void addLoad(GunAction a, boolean authored) {
        if (def.animations().containsKey(a) || !authored) {
            steps.add(step(a));
        }
    }

    /** Queued steps of the running action, start offsets in s from its start. */
    public void steps(StepSink sink) {
        float t = 0;
        for (Step st : steps) {
            sink.step(st.action, t);
            t += st.duration;
        }
    }

    @FunctionalInterface
    public interface StepSink {
        void step(GunAction action, float offset);
    }

    /** Ends the running action, crossfading to the base. */
    public void cancel(float now) {
        if (!steps.isEmpty()) {
            freeze(now, FADE_S);
            steps.clear();
        }
    }

    public boolean busy(float now) {
        return !steps.isEmpty() && now < actionEnd;
    }

    @Nullable
    public GunAction action(float now) {
        return busy(now) ? stepAt(now - actionStart).action : null;
    }

    /** Called per tick; a change fades unless an action covers it. */
    public void base(Base b, float now) {
        if (b == base) {
            return;
        }
        if (steps.isEmpty()) {
            freeze(now, FADE_S);
        }
        base = b;
        baseStart = now;
    }

    public Base base() {
        return base;
    }

    /** {@code ads}, {@code bipod}: eased progress [0, 1] for the scrubbed bases. */
    public Sample sample(float now, float ads, float bipod, Sample out) {
        if (!steps.isEmpty() && now >= actionEnd) {
            resolve(actionEnd, ads, bipod, out);
            beginFade(out.clip, out.time, actionEnd, FADE_S);
            steps.clear();
        }
        resolve(now, ads, bipod, out);
        if (fading && now < fadeStart + fadeLen) {
            float f = (now - fadeStart) / fadeLen;
            out.fromClip = fadeClip;
            out.fromTime = fadeTime;
            out.weight = f * f * (3 - 2 * f);
        } else {
            fading = false;
            out.fromClip = null;
            out.weight = 1;
        }
        return out;
    }

    private void start(float now, float fade) {
        freeze(now, fade);
        steps.clear();
        actionStart = now;
    }

    /** Snapshot of what is on screen now becomes the fade source. */
    private void freeze(float now, float fade) {
        sample(now, adsHint, bipodHint, scratch);
        beginFade(scratch.clip, scratch.time, now, fade);
    }

    /** Scrub inputs used for fade snapshots between frames. */
    public void hints(float ads, float bipod) {
        adsHint = ads;
        bipodHint = bipod;
    }

    private void beginFade(@Nullable String clip, float time, float at, float len) {
        fading = true;
        fadeClip = clip;
        fadeTime = time;
        fadeStart = at;
        fadeLen = len;
    }

    private Step stepAt(float e) {
        for (int i = 0; i < steps.size() - 1; i++) {
            Step s = steps.get(i);
            if (e < s.duration) {
                return s;
            }
            e -= s.duration;
        }
        return steps.getLast();
    }

    /** Action clip; clipless step => base pose, still reporting the action. */
    private void resolve(float now, float ads, float bipod, Sample out) {
        if (!steps.isEmpty()) {
            resolveAction(now, out);
            if (out.clip != null) {
                return;
            }
            GunAction a = out.action;
            resolveBase(now, ads, bipod, out);
            out.action = a;
            return;
        }
        resolveBase(now, ads, bipod, out);
        out.action = null;
    }

    private void resolveAction(float now, Sample out) {
        float e = Math.max(0, now - actionStart);
        Step s = steps.getLast();
        for (int i = 0; i < steps.size(); i++) {
            Step c = steps.get(i);
            if (e < c.duration || i == steps.size() - 1) {
                s = c;
                break;
            }
            e -= c.duration;
        }
        out.action = s.action;
        if (s.segs == null) {
            out.clip = null;
            return;
        }
        at(s.segs, e, false, out);
    }

    private void resolveBase(float now, float ads, float bipod, Sample out) {
        List<GunDef.Segment> segs;
        switch (base) {
            case AIM -> {
                segs = def.animations().get(GunAction.AIM);
                if (segs != null) {
                    at(segs, ads * ActionTimes.seconds(segs), false, out);
                    return;
                }
            }
            case BIPOD -> {
                segs = def.animations().get(GunAction.BIPOD);
                if (segs != null) {
                    at(segs, bipod * ActionTimes.seconds(segs), false, out);
                    return;
                }
            }
            case SPRINT -> {
                segs = def.animations().get(GunAction.SPRINT);
                if (segs != null) {
                    at(segs, now - baseStart, true, out);
                    return;
                }
            }
            default -> {
            }
        }
        segs = base == Base.IDLE_EMPTY ? def.animations().getOrDefault(GunAction.IDLE_EMPTY,
                def.animations().get(GunAction.IDLE)) : def.animations().get(GunAction.IDLE);
        if (segs == null) {
            out.clip = null;
            return;
        }
        at(segs, now - baseStart, true, out);
    }

    /** Clip + clip time {@code e} s into {@code segs}; past the end holds the last segment's end. */
    static void at(List<GunDef.Segment> segs, float e, boolean loop, Sample out) {
        if (loop) {
            float total = ActionTimes.seconds(segs);
            e = total > 0 ? e % total : 0;
        }
        for (GunDef.Segment s : segs) {
            float d = duration(s);
            if (e < d) {
                out.clip = s.clip();
                out.time = s.start() == s.end() ? s.start() : s.start() + e * s.speed();
                return;
            }
            e -= d;
        }
        GunDef.Segment last = segs.getLast();
        out.clip = last.clip();
        out.time = last.end();
    }

    static float duration(GunDef.Segment s) {
        return GunSoundKeys.duration(s);
    }

    @Nullable
    private GunAction pick(GunAction a, GunAction fallback) {
        return def.animations().containsKey(a) ? a : def.animations().containsKey(fallback) ? fallback : null;
    }

    private Step step(GunAction a) {
        List<GunDef.Segment> segs = def.animations().get(a);
        return new Step(a, segs, segs != null ? ActionTimes.seconds(segs) : ActionTimes.fallbackSeconds(a));
    }
}
