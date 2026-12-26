package com.wf.mineassault.anim;

import com.wf.mineassault.fx.GunSoundKeys;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.gun.GunLogic;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * First-person animation state of one held gun; pure over the def and a clock in seconds.
 * Base = idle / idleEmpty / aim (scrubbed by ADS); one-shot action sequences over it. Unmasked sprint clip unused:
 * whole-model loops framed for pack cameras leave the metric pose's view => {@code WeaponPose} sprint turn. Additive layers over
 * both, never faded: bipod (scrubbed by deploy progress), selector (scrubbed by fire mode). Masked sprint
 * ({@link GunDef.Sprint#masked}): override layer weighted by sprint, faded out over {@link #FADE_S} while an action runs.
 * Fire (cycle) = overlay on the nodes its clip drives, base live under it: never a pose switch (kick = procedural).
 * Every switch crossfades, step boundaries inside a sequence too (windows of different clips, or bound separately, end
 * and start apart: hard switch => one-frame hand teleport), except a boundary that is itself a continuation (same
 * clip, next window's start == previous window's end): outgoing poses stacked, newest first
 * {@code w = remaining * smooth(progress)}, oldest takes the rest (GemRender {@code Crossfade} rule). Outgoing clip time runs on, held at its segment end; scrubbed
 * and static poses held.
 */
public final class GunAnimator {
    public static final float FADE_S = GunDef.DEFAULT_FADE_S;
    /**
     * Fire overlay fade-out over the end of its clip. No fade-in: frame 0 = closed bolt = rest, a shot fires from it;
     * a 0.03 s fade-in ate ~40% of bolt travel (cycles peak 0.017..0.033 s).
     */
    public static final float FIRE_OUT_S = 0.06F;
    /** Bolt out-and-back of a fire clip, s (peaks 0.017..0.033 s); the clip's tail beyond it is recoil settle. */
    public static final float FIRE_CYCLE_S = 0.066F;
    /** Fire clip speed-up cap. */
    public static final float FIRE_MAX_SPEED = 3F;
    /** Open bolt, sear to sear, s, shot interval permitting: fire clips peak within one 60 Hz frame, read static. */
    public static final float OPEN_CYCLE_S = 0.1F;
    /** Share of the open-bolt cycle running home. */
    static final float OPEN_HOME = 0.3F;

    public enum Base {IDLE, IDLE_EMPTY, AIM}

    /** Outgoing poses kept; an older one is dropped (oldest takes the rest => its weight moves up one). */
    public static final int MAX_FADES = 6;
    public static final int MAX_STATE_LAYERS = GunDef.MAX_ANIMATION_LAYERS;

    /** {@code clip == null} => rest pose. */
    public static final class Sample {
        @Nullable
        public String clip;
        public float time;
        /** Weight of {@code clip}; 1 => no blend. */
        public float weight = 1;
        @Nullable
        public GunAction action;
        /** s into {@link #action}'s step; clipless steps too (procedural mode switch). */
        public float actionElapsed;
        /** Clip time {@link #action}'s step starts at. */
        public float stepStart;
        /** loadLoop steps of the running load already finished: rounds seated, the server's count may trail them. */
        public int loaded;
        /** Outgoing layers, newest first; weights sum to {@code 1 - weight}. */
        public int fromCount;
        public final String[] fromClip = new String[MAX_FADES];
        public final float[] fromTime = new float[MAX_FADES];
        public final float[] fromWeight = new float[MAX_FADES];
        /** Base stack: {@code clip} then the outgoing layers; index 0 = {@code clip}. */
        public int baseCount() {
            return 1 + fromCount;
        }

        @Nullable
        public String baseClip(int i) {
            return i == 0 ? clip : fromClip[i - 1];
        }

        public float baseTime(int i) {
            return i == 0 ? time : fromTime[i - 1];
        }

        public float baseWeight(int i) {
            return i == 0 ? weight : fromWeight[i - 1];
        }

        public void setBaseWeight(int i, float w) {
            if (i == 0) weight = w;
            else fromWeight[i - 1] = w;
        }

        /** Additive layers ({@link #layers}); clip null => off. */
        @Nullable
        public String bipodClip;
        public float bipodTime;
        @Nullable
        public String selectorClip;
        public float selectorTime;
        /** Selector position, fire-mode index (fractional while moving) ({@link #layers}). */
        public float selectorMode;
        /** Stoppage shown: action parts held no further shut than the {@code unjam} clip's first frame. */
        public boolean jammed;
        /** {@code windup} spin 0..1 ({@link GunAnimator#spin}): the rotor's rate. */
        public float spin;
        /** Named persistent state layers, in stable name order. */
        public int stateLayerCount;
        public final String[] stateLayerName = new String[MAX_STATE_LAYERS];
        public final String[] stateLayerClip = new String[MAX_STATE_LAYERS];
        public final float[] stateLayerTime = new float[MAX_STATE_LAYERS];
        public final float[] stateLayerWeight = new float[MAX_STATE_LAYERS];
        public final boolean[] stateLayerAdditive = new boolean[MAX_STATE_LAYERS];
        /** Fire overlay on the nodes its clip drives; base stack x {@code 1 - fireWeight} there. Null => off. */
        @Nullable
        public String fireClip;
        public float fireTime;
        public float fireWeight;
        /** Masked sprint layer, lerped in by {@code sprintWeight} on {@code def.sprint().nodes()}; clip null => off. */
        @Nullable
        public String sprintClip;
        public float sprintTime;
        public float sprintWeight;
        /** Trigger finger travel 0..1: follows the held trigger, independent of the action cycle. */
        public float triggerPull;
        /** Open bolt: 1 on the sear .. 0 home; NaN => other actions. */
        public float sear = Float.NaN;
        /** Open bolt found home by the running action: its clip moves it up to its furthest pull, {@link #sear} past it. */
        public boolean racking;
        /** Clip-time rate at {@code time} (0 = held), and the clip time it holds at. */
        float speed;
        float holdAt;
        /** {@code idleEmpty} under the nodes each override layer leaves undriven (locked bolt kept); null => rest. */
        @Nullable
        public String underClip;
        public float underTime;
    }

    /** Pose that was on top: {@code clip} at {@code time + (now - at) * speed}, held at {@code holdAt}. */
    private static final class Fade {
        @Nullable
        String clip;
        float time;
        float speed;
        float holdAt;
        float at;
        float fadeStart;
        float fadeLen;

        float progress(float now) {
            return fadeLen <= 0 ? 1 : (now - fadeStart) / fadeLen;
        }
    }

    /** {@code segs == null}: no clip, base pose shown for {@code duration}. */
    private record Step(GunAction action, @Nullable List<GunDef.Segment> segs, float duration) {
    }

    private static final float PULL_SECONDS = 0.04F;
    private static final float RELEASE_SECONDS = 0.07F;
    private float triggerProgress;
    private float spin;
    private float triggerBlade = Float.NaN;
    private float pull;
    private float pullAt;

    private final GunDef def;
    private final Map<GunAction, List<GunDef.Segment>> animations;
    /** Armed underbarrel weapon with an animation family: base + actions resolve on its animations; null => host. */
    @Nullable
    private GunDef under;
    private final List<Step> steps = new ArrayList<>();
    @Nullable
    private Step fire;
    private float fireStart;
    /** Fire clip playback rate, >= 1. */
    private float fireRate = 1;
    private float fireEnd;
    private float actionStart;
    private float actionEnd;
    /** Second the running action shows the ammo readout; infinite => never / claimed / interrupted. */
    private float revealAt = Float.POSITIVE_INFINITY;
    static final float CLEAR_WAIT_S = 1;
    private boolean jammed;
    /** End of the last {@code unjam}. */
    private float clearedAt = Float.POSITIVE_INFINITY;
    /** Step of {@link #steps} last sampled; crossing into a later one pushes the previous step's end. */
    private int shownStep;
    private Base base = Base.IDLE;
    /** {@link #base} when the running steps started: the server chambers at the magazine commit, before CHARGE. */
    private Base stepsBase = Base.IDLE;
    private float baseStart;
    private final boolean openBolt;
    private float openStart = Float.NEGATIVE_INFINITY;
    private float openCycle;
    private float sear;
    private float searAt;
    /** Top's own fade in. */
    private float fadeStart;
    private float fadeLen;
    /** Oldest first. */
    private final Fade[] fades = new Fade[MAX_FADES];
    private int fadeCount;
    private final Sample scratch = new Sample();
    private final Sample layer = new Sample();
    private final Sample underScratch = new Sample();
    private final List<LayerState> stateLayers = new ArrayList<>();
    private float adsHint;
    /** Horizontal blocks moved sprinting ({@link GunDef.Sprint#move} clock). */
    private float stride;
    /** Sprint layer gate: {@code gateFrom} at {@code gateAt}, easing to 0 ({@code gateDown}) or 1 over FADE_S. */
    private float gateFrom = 1;
    private float gateAt;
    private boolean gateDown;

    public static Base base(GunDef def, float ads, boolean empty) {
        return ads > 0 && def.animations().containsKey(GunAction.AIM) ? Base.AIM
                : empty ? Base.IDLE_EMPTY : Base.IDLE;
    }

    /**
     * Additive layers: {@code bipod} clip at deploy progress {@code bipod}; {@code selector} clip at
     * {@code mode / (fireModes - 1)} of its length ({@code mode}: fire-mode index, fractional while moving). 0 => off
     * (first frame = base: no delta). {@code sprint}: masked sprint layer weight before the action gate.
     */
    public void layers(float bipod, float mode, float sprint, boolean triggerHeld, float now, Sample out) {
        layers(bipod, mode, sprint, triggerHeld, false, now, out);
    }

    public void layers(float bipod, float mode, float sprint, boolean triggerHeld, boolean altTriggerHeld,
                       float now, Sample out) {
        List<GunDef.Segment> segs = animations.get(GunAction.BIPOD);
        out.bipodClip = null;
        if (segs != null && bipod > 0) {
            at(segs, bipod * GunDef.Segment.seconds(segs), false, layer);
            out.bipodClip = layer.clip;
            out.bipodTime = layer.time;
        }
        segs = animations.get(GunAction.SELECTOR);
        out.selectorMode = mode;
        out.selectorClip = null;
        if (segs != null && mode > 0) {
            at(segs, mode / (def.fireModes().size() - 1) * GunDef.Segment.seconds(segs), false, layer);
            out.selectorClip = layer.clip;
            out.selectorTime = layer.time;
        }
        float dt = Math.max(now - pullAt, 0);
        pullAt = now;
        pull = !Float.isNaN(triggerBlade) ? triggerBlade : triggerHeld ? Math.min(pull + dt / PULL_SECONDS, 1)
                : Math.max(pull - dt / RELEASE_SECONDS, 0);
        out.triggerPull = pull;
        out.spin = spin;
        out.stateLayerCount = 0;
        for (LayerState stateLayer : stateLayers) {
            stateLayer.sample(triggerHeld, altTriggerHeld, triggerProgress, now, out);
        }
        segs = animations.get(GunAction.SPRINT);
        out.sprintClip = null;
        float w = sprint * gate(now);
        if (segs != null && def.sprint().masked() && w > 0) {
            at(segs, sprintClock(now), true, layer);
            out.sprintClip = layer.clip;
            out.sprintTime = layer.time;
            out.sprintWeight = w;
        }
    }

    /**
     * Trigger readiness 0..1 (pull / charge fraction, spin) for {@code trigger_progress} layers; {@code blade}: trigger
     * blade travel 0..1 (double-action pull), NaN => eased from the held key. Set before {@link #layers}.
     */
    public void trigger(float progress, float blade) {
        triggerProgress = progress;
        triggerBlade = blade;
    }

    /** {@code windup} spin 0..1; set before {@link #layers}. */
    public void spin(float spin) {
        this.spin = spin;
    }

    /** Compatibility overload for callers that do not provide trigger state. */
    public void layers(float bipod, float mode, float sprint, float now, Sample out) {
        layers(bipod, mode, sprint, false, now, out);
    }

    private static float motionSeconds(@Nullable GunDef.Segment motion) {
        if (motion == null) {
            return 0;
        }
        return motion.start() == motion.end() ? 1 / motion.speed()
                : Math.abs(motion.end() - motion.start()) / motion.speed();
    }

    private static float motionTime(GunDef.Segment motion, float elapsed) {
        if (motion.start() == motion.end()) return motion.start();
        return motion.reverse() ? motion.end() - elapsed * motion.speed()
                : motion.start() + elapsed * motion.speed();
    }

    private enum LayerPhase {OFF, ENTER, LOOP, EXIT}

    private static final class LayerState {
        private final String name;
        private final GunDef.AnimationLayer definition;
        private LayerPhase phase = LayerPhase.OFF;
        private float phaseStart;
        private float activationStart;

        private LayerState(String name, GunDef.AnimationLayer definition) {
            this.name = name;
            this.definition = definition;
        }

        private void sample(boolean triggerHeld, boolean altTriggerHeld, float progress, float now, Sample out) {
            // TODO: Drive rotary mechanisms from RPM and model-axis metadata instead of authored loop time.
            if (definition.activation() == GunDef.LayerActivation.TRIGGER_PROGRESS) {
                GunDef.Segment m = definition.loop();
                if (progress <= 0) {
                    return;
                }
                int index = out.stateLayerCount++;
                out.stateLayerName[index] = name;
                out.stateLayerClip[index] = m.clip();
                out.stateLayerTime[index] = motionTime(m, progress * motionSeconds(m));
                out.stateLayerWeight[index] = 1;
                out.stateLayerAdditive[index] = definition.blend() == GunDef.LayerBlend.ADDITIVE;
                return;
            }
            boolean active = switch (definition.activation()) {
                case TRIGGER_HELD -> triggerHeld;
                case ALT_TRIGGER_HELD -> altTriggerHeld;
                case TRIGGER_PROGRESS -> throw new IllegalStateException();
            };
            if (active && (phase == LayerPhase.OFF || phase == LayerPhase.EXIT)) {
                phase = definition.enter() == null ? LayerPhase.LOOP : LayerPhase.ENTER;
                phaseStart = activationStart = now;
            } else if (!active && (phase == LayerPhase.ENTER || phase == LayerPhase.LOOP)) {
                phase = definition.exit() == null && definition.fadeOut() <= 0 ? LayerPhase.OFF : LayerPhase.EXIT;
                phaseStart = now;
            }
            if (phase == LayerPhase.ENTER && now - phaseStart >= motionSeconds(definition.enter())) {
                if (definition.loop() != null) {
                    phase = LayerPhase.LOOP;
                    phaseStart += motionSeconds(definition.enter());
                } else if (!active) {
                    phase = definition.exit() == null && definition.fadeOut() <= 0 ? LayerPhase.OFF : LayerPhase.EXIT;
                    phaseStart = now;
                }
            }
            if (phase == LayerPhase.EXIT
                    && now - phaseStart >= Math.max(motionSeconds(definition.exit()), definition.fadeOut())) {
                phase = LayerPhase.OFF;
            }
            if (phase == LayerPhase.OFF) {
                return;
            }
            GunDef.Segment motion = switch (phase) {
                case ENTER -> definition.enter();
                case LOOP -> definition.loop();
                case EXIT -> definition.exit() == null ? definition.loop() : definition.exit();
                case OFF -> null;
            };
            if (motion == null) {
                return;
            }
            float elapsed = Math.max(0, now - phaseStart);
            if (phase == LayerPhase.LOOP || phase == LayerPhase.EXIT && definition.exit() == null) {
                float duration = motionSeconds(motion);
                elapsed = duration > 0 ? elapsed % duration : 0;
            } else {
                elapsed = Math.min(elapsed, motionSeconds(motion));
            }
            float weight = switch (phase) {
                case EXIT -> definition.fadeOut() <= 0 ? 0 :
                        1 - smooth((now - phaseStart) / definition.fadeOut());
                case ENTER, LOOP -> definition.fadeIn() <= 0 ? 1 :
                        smooth((now - activationStart) / definition.fadeIn());
                case OFF -> 0;
            };
            if (weight <= 0) {
                return;
            }
            int index = out.stateLayerCount++;
            out.stateLayerName[index] = name;
            out.stateLayerClip[index] = motion.clip();
            out.stateLayerTime[index] = motionTime(motion, elapsed);
            out.stateLayerWeight[index] = weight;
            out.stateLayerAdditive[index] = definition.blend() == GunDef.LayerBlend.ADDITIVE;
        }
    }

    /** {@link GunDef.Sprint#move} clock input; set before {@link #sample} / {@link #layers}. */
    public void stride(float blocks) {
        stride = blocks;
    }

    private float sprintClock(float now) {
        return def.sprint().move() ? stride * GunDef.Sprint.MOVE_S_PER_BLOCK : now - baseStart;
    }

    private float gate(float now) {
        float f = smooth((now - gateAt) / FADE_S);
        return gateFrom + ((gateDown ? 0 : 1) - gateFrom) * f;
    }

    private void gate(boolean down, float now) {
        gateFrom = gate(now);
        gateAt = now;
        gateDown = down;
    }

    /** Bipod progress per tick: 1 over the {@code bipod} clip, instant without one. */
    public static float bipodStep(GunDef def) {
        List<GunDef.Segment> segs = def.animations().get(GunAction.BIPOD);
        float s = segs == null ? 0 : GunDef.Segment.seconds(segs);
        return s > 0 ? 1 / (20 * s) : 1;
    }

    /** Selector per tick, fire-mode index units: one mode per {@code modeSwitch} ({@link ActionTimes}), else instant. */
    public static float selectorStep(GunDef def) {
        float s = ActionTimes.ticks(def, GunAction.MODE_SWITCH) / 20F;
        return s > 0 ? 1 / (20 * s) : Float.MAX_VALUE;
    }

    public static boolean reloading(GunAction a) {
        return switch (a) {
            case RELOAD_TACTICAL, RELOAD_EMPTY, RELOAD_QUICK, MAG_IN_TACTICAL, MAG_IN_EMPTY, LOAD_START, LOAD_START_EMPTY,
                 LOAD_LOOP, LOAD_END, UNLOAD, BELT_LINK, BELT_FEED, BELT_FEED_OPEN, BELT_REMOVE, CHARGE ->
                    true;
            default -> false;
        };
    }

    /** Magazine node drawn: seated, or a reload clip carrying one. */
    public static boolean showsMag(boolean seated, @Nullable GunAction action) {
        return seated || action != null && reloading(action);
    }

    public GunAnimator(GunDef def) {
        this.def = def;
        animations = def.animations();
        openBolt = openBolt(def);
        def.layers().entrySet().stream().sorted(Comparator.comparing(Map.Entry::getKey))
                .forEach(e -> stateLayers.add(new LayerState(e.getKey(), e.getValue())));
        for (int i = 0; i < MAX_FADES; i++) {
            fades[i] = new Fade();
        }
    }

    public GunDef def() {
        return def;
    }

    static boolean openBolt(GunDef def) {
        return def.action() == GunDef.Action.OPEN && def.animations().containsKey(GunAction.CHARGE)
                && !GunLogic.powered(def);
    }

    /**
     * Underbarrel {@code weapon} armed (null: the host). One with an animation family drives base + actions from its
     * animations (motions on the host; its own model's clips => base held as long). A base change fades unless an
     * action covers it.
     */
    public void under(@Nullable GunDef weapon, float now) {
        GunDef next = weapon == null || weapon.animationFamily() == null ? null : weapon;
        if (next == under) {
            return;
        }
        if (steps.isEmpty()) {
            freeze(now, FADE_S);
        }
        under = next;
        baseStart = now;
        revealAt = Float.POSITIVE_INFINITY;
    }

    /** {@link #under} drives base + actions. */
    public boolean underMotions() {
        return under != null;
    }

    /** Animations base + actions resolve on. */
    private Map<GunAction, List<GunDef.Segment>> set() {
        return under != null ? under.animations() : animations;
    }

    /** {@link #base(GunDef, float, boolean)} over {@link #under}'s animations when armed. */
    public Base baseFor(float ads, boolean empty) {
        return ads > 0 && set().containsKey(GunAction.AIM) ? Base.AIM : empty ? Base.IDLE_EMPTY : Base.IDLE;
    }

    /** Equip: draw / drawEmpty, no fade in. */
    public void equip(boolean empty, float now) {
        steps.clear();
        fire = null;
        revealAt = Float.POSITIVE_INFINITY;
        fadeCount = 0;
        fadeLen = 0;
        base = stepsBase = empty ? Base.IDLE_EMPTY : Base.IDLE;
        sear = empty && !set().containsKey(GunAction.IDLE_EMPTY) ? 0 : 1;
        baseStart = now;
        gateFrom = 1;
        gateDown = false;
        GunAction a = pick(empty ? GunAction.DRAW_EMPTY : GunAction.DRAW, GunAction.DRAW);
        shownStep = 0;
        if (a != null) {
            steps.add(step(a));
            actionStart = now;
            actionEnd = now + steps.getFirst().duration;
        }
    }

    /** One-shot action with PACK_FORMAT fallbacks; no clip anywhere in the chain => base held for the fallback time. */
    public void play(GunAction a, float now) {
        play(a, now, Float.POSITIVE_INFINITY);
    }

    /**
     * {@link #play(GunAction, float)}; a fire clip whose bolt cycle ({@link #FIRE_CYCLE_S}) exceeds {@code cycleS}
     * (the shot's real interval) runs faster to close in it, at most {@link #FIRE_MAX_SPEED}x. Otherwise real speed.
     */
    public void play(GunAction a, float now, float cycleS) {
        if (firing(a)) {
            openStart = now;
            openCycle = Math.min(cycleS, OPEN_CYCLE_S);
            fire(step(chosen(a)), now, Math.clamp(FIRE_CYCLE_S / Math.max(cycleS, 1e-3F), 1, FIRE_MAX_SPEED));
            return;
        }
        fire = null;
        start(now, FADE_S);
        steps.add(step(chosen(a)));
        actionEnd = now + steps.getFirst().duration;
        revealAt = now + revealAfter(steps.getFirst());
        if (steps.getFirst().action == GunAction.UNJAM) clearedAt = actionEnd;
    }

    /** Commit of a mag check / inspect clip; mag check without one => its end. */
    private float revealAfter(Step st) {
        boolean check = st.action == GunAction.MAG_CHECK;
        if (!check && st.action != GunAction.INSPECT && st.action != GunAction.INSPECT_EMPTY) {
            return Float.POSITIVE_INFINITY;
        }
        Float commit = st.segs == null ? null : (under != null ? under : def).commits().get(st.action);
        return commit != null ? commit : check ? st.duration : Float.POSITIVE_INFINITY;
    }

    /** True once, at the running action's reveal point; an action replaced or cancelled before it never reveals. */
    public boolean claimReveal(float now) {
        if (now < revealAt - 1e-4F) {
            return false;
        }
        revealAt = Float.POSITIVE_INFINITY;
        return true;
    }

    /** {@code a}'s clip if authored, else base held {@code seconds} (server-timed clipless actions). */
    public void hold(GunAction a, float now, float seconds) {
        fire = null;
        start(now, FADE_S);
        steps.add(set().containsKey(a) ? step(a) : new Step(a, null, seconds));
        actionEnd = now + steps.getFirst().duration;
    }

    /**
     * {@code other}'s running action (underbarrel's, just started): {@link #under} => its steps resolved here (motions
     * play), else clipless steps (base held as long).
     */
    public void mirror(GunAnimator other, float now) {
        fire = null;
        start(now, FADE_S);
        for (Step st : other.steps) {
            steps.add(under != null ? step(st.action) : new Step(st.action, null, st.duration));
        }
        actionEnd = now + (other.actionEnd - other.actionStart);
        revealAt = other.revealAt;
    }

    /** Running action's start / end on the {@link LocalGun} clock, s (hold editor: the preview scrubber). */
    public float actionStartS() {
        return actionStart;
    }

    public float actionEndS() {
        return actionEnd;
    }

    /** Running action's weight, eased in and out over {@code fade} s at its ends; none => 0. */
    public float reach(float now, float fade) {
        return busy(now) ? Math.min(smooth((now - actionStart) / fade), smooth((actionEnd - now) / fade)) : 0;
    }

    /** {@code GunActions.magazineSteps} in order, one action. */
    public void sequence(List<GunAction> actions, float now) {
        start(now, FADE_S);
        float d = 0;
        for (GunAction a : actions) {
            Step st = step(chosen(a));
            steps.add(st);
            d += st.duration;
        }
        actionEnd = now + d;
    }

    private GunAction chosen(GunAction a) {
        GunAction chosen = switch (a) {
            case FIRE_LAST -> pick(GunAction.FIRE_LAST, GunAction.FIRE);
            case FIRE_ADS -> pick(GunAction.FIRE_ADS, GunAction.FIRE);
            case FIRE_LAST_ADS -> pick(GunAction.FIRE_LAST_ADS, GunAction.FIRE_LAST, GunAction.FIRE_ADS, GunAction.FIRE);
            case RELOAD_EMPTY -> pick(GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL);
            case RELOAD_QUICK -> pick(GunAction.RELOAD_QUICK, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL);
            case TAKEDOWN_EMPTY -> pick(GunAction.TAKEDOWN_EMPTY, GunAction.TAKEDOWN);
            case INSPECT_EMPTY -> pick(GunAction.INSPECT_EMPTY, GunAction.INSPECT);
            case INSPECT_UNLOADED -> pick(GunAction.INSPECT_UNLOADED, GunAction.INSPECT_EMPTY, GunAction.INSPECT);
            case INSPECT_UNLOADED_EMPTY -> pick(GunAction.INSPECT_UNLOADED_EMPTY, GunAction.INSPECT_UNLOADED,
                    GunAction.INSPECT_EMPTY, GunAction.INSPECT);
            case DRAW_EMPTY -> pick(GunAction.DRAW_EMPTY, GunAction.DRAW);
            case IDLE_EMPTY -> pick(GunAction.IDLE_EMPTY, GunAction.IDLE);
            case UNJAM -> pick(GunActions.UNJAM);
            default -> a;
        };
        return chosen == null ? a : chosen;
    }

    /**
     * Internal feed: loadStart ({@code chamber}: loadStartEmpty), loadLoop x {@code loops}, loadEnd. Timing = server
     * {@code GunActions}: authored loadStart => absent phases take 0 s; nothing authored => fallbacks.
     */
    public void load(int loops, boolean chamber, float now) {
        start(now, FADE_S);
        boolean authored = set().containsKey(GunAction.LOAD_START);
        addLoad(chamber ? GunAction.LOAD_START_EMPTY : GunAction.LOAD_START, authored);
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

    /**
     * Internal load running in loadStart / a loadLoop: the loadLoop steps queued after it dropped (server
     * {@code GunActions} stop). -> s from {@code now} to loadEnd; -1 => no loop left to drop.
     */
    public float stopLoad(float now) {
        float t = actionStart;
        int k = 0;
        while (k < steps.size() && t + steps.get(k).duration <= now) {
            t += steps.get(k++).duration;
        }
        if (k >= steps.size() || steps.get(k).action != GunAction.LOAD_START
                && steps.get(k).action != GunAction.LOAD_START_EMPTY && steps.get(k).action != GunAction.LOAD_LOOP) {
            return -1;
        }
        t += steps.get(k).duration;
        int dropped = 0;
        while (k + 1 < steps.size() && steps.get(k + 1).action == GunAction.LOAD_LOOP) {
            steps.remove(k + 1);
            dropped++;
        }
        if (dropped == 0) {
            return -1;
        }
        float d = 0;
        for (Step s : steps) {
            d += s.duration;
        }
        actionEnd = actionStart + d;
        return t - now;
    }

    private void addLoad(GunAction a, boolean authored) {
        if (set().containsKey(a) || !authored) {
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
        fire = null;
        revealAt = Float.POSITIVE_INFINITY;
        if (!steps.isEmpty()) {
            freeze(now, FADE_S);
            steps.clear();
            gate(false, now);
        }
    }

    public boolean busy(float now) {
        return !steps.isEmpty() && now < actionEnd;
    }

    /** Running action (inspect included) ends under a fade; the shot overlays the base. */
    private void fire(Step st, float now, float rate) {
        if (!steps.isEmpty()) {
            freeze(now, FADE_S);
            steps.clear();
        }
        fire = st;
        revealAt = Float.POSITIVE_INFINITY;
        fireStart = now;
        fireRate = rate;
        fireEnd = now + st.duration / rate;
        gate(true, now);
    }

    private static float cover(float end, float now) {
        return 1 - smooth((now - (end - FIRE_OUT_S)) / FIRE_OUT_S);
    }

    /** Running step plays a clip (not the base held). */
    public boolean clipped(float now) {
        return busy(now) && stepAt(now - actionStart).segs != null;
    }

    @Nullable
    public GunAction action(float now) {
        return busy(now) ? stepAt(now - actionStart).action : fire != null && now < fireEnd ? fire.action : null;
    }

    /** Called per tick with the gun's state. */
    public void jammed(boolean jammed, float now) {
        this.jammed = jammed;
        if (!jammed && now >= clearedAt) clearedAt = Float.POSITIVE_INFINITY;
    }

    /** Played out {@code unjam} => clear while the state is due; still jammed {@link #CLEAR_WAIT_S} later => refused. */
    private boolean jamShown(float now) {
        return jammed && (now < clearedAt || now > clearedAt + CLEAR_WAIT_S);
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

    /** {@code ads}: eased progress [0, 1] scrubbing the aim base. Layers untouched ({@link #layers}). */
    public Sample sample(float now, float ads, Sample out) {
        out.jammed = jamShown(now);
        if (!steps.isEmpty() && now >= actionEnd && !takedown(steps.getLast().action)) {
            resolve(actionEnd, ads, out);
            // tail: the clip plays on past the action end while the base fades in over it
            Step last = steps.getLast();
            Float tail = last.segs == null ? null : (under != null ? under : def).tails().get(last.action);
            if (tail != null) {
                GunDef.Segment end = last.segs.getLast();
                out.time = end.playbackEnd();
                out.speed = end.reverse() ? -end.speed() : end.speed();
                out.holdAt = end.playbackEnd() + tail * out.speed;
            }
            push(out, actionEnd, tail != null ? tail : FADE_S);
            steps.clear();
            gate(false, actionEnd);
        }
        if (fire != null && now >= fireEnd) {
            fire = null;
            if (steps.isEmpty()) {
                gate(false, fireEnd);
            }
        }
        if (!steps.isEmpty() && now < actionEnd) {
            float boundary = actionStart;
            for (int k = 0; k < steps.size() - 1 && boundary + steps.get(k).duration <= now; k++) {
                boundary += steps.get(k).duration;
                if (k + 1 <= shownStep) continue;
                shownStep = k + 1;
                if (!continuous(steps.get(k), steps.get(k + 1))) {
                    resolve(boundary - 1e-4F, ads, layer);
                    push(layer, boundary, FADE_S);
                }
            }
        }
        resolve(now, ads, out);
        under(now, out);
        sear(now, out);
        fires(now, out);
        prune(now);
        out.fromCount = 0;
        if (fadeCount == 0) {
            out.weight = 1;
            return out;
        }
        out.weight = smooth(progress(now));
        float remaining = 1 - out.weight;
        for (int i = fadeCount - 1; i >= 0 && remaining > 0; i--) {
            Fade f = fades[i];
            float w = i == 0 ? remaining : remaining * smooth(f.progress(now));
            remaining -= w;
            int k = out.fromCount++;
            out.fromClip[k] = f.clip;
            float time = f.speed == 0 ? f.time : f.time + (now - f.at) * f.speed;
            out.fromTime[k] = f.speed == 0 ? f.time
                    : f.speed < 0 ? Math.max(f.holdAt, time) : Math.min(f.holdAt, time);
            out.fromWeight[k] = w;
        }
        return out;
    }

    private void under(float now, Sample out) {
        boolean locked = base == Base.IDLE_EMPTY
                || stepsBase == Base.IDLE_EMPTY && !steps.isEmpty() && steps.getLast().action == GunAction.CHARGE;
        List<GunDef.Segment> segs = locked ? set().get(GunAction.IDLE_EMPTY) : null;
        if (segs == null) {
            out.underClip = null;
            return;
        }
        at(segs, now - baseStart, true, underScratch);
        out.underClip = underScratch.clip;
        out.underTime = underScratch.time;
    }

    private void sear(float now, Sample out) {
        out.sear = Float.NaN;
        out.racking = false;
        if (!openBolt) return;
        boolean lockedDry = set().containsKey(GunAction.IDLE_EMPTY);
        boolean ready = (lockedDry || base != Base.IDLE_EMPTY) && !out.jammed;
        boolean running = !steps.isEmpty() && now < actionEnd;
        out.racking = running && (!lockedDry && stepsBase == Base.IDLE_EMPTY || stepAt(now - actionStart).action == GunAction.UNJAM);
        float t = (now - openStart) / openCycle;
        if (t >= 0 && t < 1) {
            sear = t < OPEN_HOME ? 1 - t / OPEN_HOME : ready ? smooth((t - OPEN_HOME) / (1 - OPEN_HOME)) : 0;
        } else if (out.racking || out.jammed) {
            sear = ready ? 1 : 0;
        } else {
            float step = Math.max(now - searAt, 0) / FADE_S;
            sear = ready ? Math.min(sear + step, 1) : Math.max(sear - step, 0);
        }
        searAt = now;
        out.sear = sear;
    }

    private void fires(float now, Sample out) {
        out.fireClip = null;
        if (fire == null) {
            return;
        }
        if (out.action == null) {
            out.action = fire.action;
        }
        if (fire.segs != null) {
            at(fire.segs, (now - fireStart) * fireRate, false, layer);
            out.fireClip = layer.clip;
            out.fireTime = layer.time;
            out.fireWeight = cover(fireEnd, now);
        }
    }

    /** Takedown end frame held until the item swap ({@link ActionTimes#takedownSeconds}). */
    private static boolean takedown(GunAction a) {
        return a == GunAction.TAKEDOWN || a == GunAction.TAKEDOWN_EMPTY;
    }

    private float progress(float now) {
        return fadeLen <= 0 ? 1 : (now - fadeStart) / fadeLen;
    }

    private static float smooth(float f) {
        if (f >= 1) {
            return 1;
        }
        f = Math.max(0, f);
        return f * f * (3 - 2 * f);
    }

    /** Fully faded-in layer => everything under it gone. */
    private void prune(float now) {
        if (progress(now) >= 1) {
            fadeCount = 0;
            return;
        }
        for (int i = fadeCount - 1; i > 0; i--) {
            if (fades[i].progress(now) >= 1) {
                drop(i);
                return;
            }
        }
    }

    /** Drops the {@code n} oldest. */
    private void drop(int n) {
        for (int k = 0; k < n; k++) {
            Fade gone = fades[0];
            System.arraycopy(fades, 1, fades, 0, fadeCount - 1);
            fades[--fadeCount] = gone;
        }
    }

    /** Top pose {@code top} (resolved at {@code now}) goes under; new top fades in over {@code len}. */
    private void push(Sample top, float now, float len) {
        prune(now);
        if (fadeCount == MAX_FADES) {
            drop(1);
        }
        Fade f = fades[fadeCount++];
        f.clip = top.clip;
        f.time = top.time;
        f.speed = top.speed;
        f.holdAt = top.holdAt;
        f.at = now;
        f.fadeStart = fadeStart;
        f.fadeLen = fadeLen;
        fadeStart = now;
        fadeLen = len;
    }

    private void start(float now, float fade) {
        freeze(now, fade);
        steps.clear();
        stepsBase = base;
        shownStep = 0;
        actionStart = now;
        revealAt = Float.POSITIVE_INFINITY;
        if (now < clearedAt) clearedAt = Float.POSITIVE_INFINITY;
        gate(true, now);
    }

    /** What is on top now goes under the fade. */
    private void freeze(float now, float fade) {
        sample(now, adsHint, scratch);
        push(scratch, now, fade);
    }

    /** Scrub input used for fade snapshots between frames. */
    public void hints(float ads) {
        adsHint = ads;
    }

    /**
     * Draw / takedown progress toward the on-screen end: draw 0 -> 1, takedown 1 -> 0 (held end frame 0); NaN for
     * any other action.
     */
    public float drawProgress(float now) {
        if (steps.isEmpty()) return Float.NaN;
        GunAction a = steps.getFirst().action;
        boolean draw = a == GunAction.DRAW || a == GunAction.DRAW_EMPTY;
        if (!draw && !takedown(a)) return Float.NaN;
        float f = now >= actionEnd ? 1 : stepFraction(now);
        return draw ? f : 1 - f;
    }

    /** Running step's elapsed fraction [0, 1]; idle => 0. */
    public float stepFraction(float now) {
        if (!busy(now)) return 0;
        float e = now - actionStart;
        for (int i = 0; i < steps.size(); i++) {
            float d = steps.get(i).duration;
            if (e < d || i == steps.size() - 1) return d > 0 ? Math.clamp(e / d, 0, 1) : 1;
            e -= d;
        }
        return 0;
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
    private void resolve(float now, float ads, Sample out) {
        out.loaded = 0;
        if (!steps.isEmpty()) {
            resolveAction(now, out);
            if (out.clip != null) {
                return;
            }
            GunAction a = out.action;
            resolveBase(now, ads, out);
            out.action = a;
            return;
        }
        resolveBase(now, ads, out);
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
            if (c.action == GunAction.LOAD_LOOP) out.loaded++;
        }
        out.action = s.action;
        out.actionElapsed = e;
        if (s.segs == null) {
            out.clip = null;
            out.speed = 0;
            return;
        }
        out.stepStart = s.segs.getFirst().playbackStart();
        at(s.segs, e, false, out);
    }

    private void resolveBase(float now, float ads, Sample out) {
        Map<GunAction, List<GunDef.Segment>> animations = set();
        List<GunDef.Segment> segs;
        switch (base) {
            case AIM -> {
                segs = animations.get(GunAction.AIM);
                if (segs != null) {
                    at(segs, ads * GunDef.Segment.seconds(segs), false, out);
                    out.speed = 0;
                    return;
                }
            }
            default -> {
            }
        }
        segs = base == Base.IDLE_EMPTY ? animations.getOrDefault(GunAction.IDLE_EMPTY,
                animations.get(GunAction.IDLE)) : animations.get(GunAction.IDLE);
        if (segs == null) {
            out.clip = null;
            out.speed = 0;
            return;
        }
        at(segs, now - baseStart, true, out);
    }

    /** {@code idle} at its start: the pose a family motion starts from. */
    public static void idle(GunDef def, Sample out) {
        out.underClip = null;
        out.sear = Float.NaN;
        out.weight = 1;
        out.fromCount = 0;
        out.action = null;
        List<GunDef.Segment> idle = def.animations().get(GunAction.IDLE);
        if (idle == null) {
            out.clip = null;
            return;
        }
        at(idle, 0, false, out);
    }

    /** Idle full-ADS pose: {@code aim} at its end, else {@code idle} ({@code empty}: {@code idleEmpty}) at its start. */
    public static void reference(GunDef def, boolean empty, Sample out) {
        out.underClip = null;
        out.sear = Float.NaN;
        out.weight = 1;
        out.fromCount = 0;
        out.action = null;
        List<GunDef.Segment> aim = def.animations().get(GunAction.AIM);
        List<GunDef.Segment> idle = def.animations().get(GunAction.IDLE);
        List<GunDef.Segment> segs = aim != null ? aim
                : empty ? def.animations().getOrDefault(GunAction.IDLE_EMPTY, idle) : idle;
        if (segs == null) {
            out.clip = null;
            return;
        }
        at(segs, aim != null ? GunDef.Segment.seconds(segs) : 0, false, out);
    }

    /** Clip + clip time {@code e} s into {@code segs}; past the end holds the last segment's end. */
    public static void at(List<GunDef.Segment> segs, float e, boolean loop, Sample out) {
        if (loop) {
            float total = GunDef.Segment.seconds(segs);
            e = total > 0 ? e % total : 0;
        }
        for (GunDef.Segment s : segs) {
            float d = duration(s);
            if (e < d) {
                out.clip = s.clip();
                out.time = s.start() == s.end() ? s.start() : motionTime(s, e);
                out.speed = s.start() == s.end() ? 0 : s.reverse() ? -s.speed() : s.speed();
                out.holdAt = s.playbackEnd();
                return;
            }
            e -= d;
        }
        GunDef.Segment last = segs.getLast();
        out.clip = last.clip();
        out.time = last.playbackEnd();
        out.speed = 0;
        out.holdAt = last.playbackEnd();
    }

    static float duration(GunDef.Segment s) {
        return GunSoundKeys.duration(s);
    }

    /** First with a clip; none => null. */
    @Nullable
    private GunAction pick(GunAction... chain) {
        for (GunAction a : chain) {
            if (set().containsKey(a)) {
                return a;
            }
        }
        return null;
    }

    public static boolean firing(@Nullable GunAction a) {
        return a == GunAction.FIRE || a == GunAction.FIRE_LAST || a == GunAction.FIRE_ADS
                || a == GunAction.FIRE_LAST_ADS;
    }

    /** Shot clip: ADS variants while aimed past half (MW {@code aimState} at the shot). */
    public static GunAction shotAction(boolean last, boolean aimed) {
        return aimed ? last ? GunAction.FIRE_LAST_ADS : GunAction.FIRE_ADS : last ? GunAction.FIRE_LAST : GunAction.FIRE;
    }

    /** Takedown clip length + fade (empty variant by {@code empty}); 0 => none authored. */
    public float takedown(boolean empty) {
        return ActionTimes.takedownSeconds(under != null ? under : def, empty);
    }

    /** {@link #under}: its model's clips (not the host's) => base held as long. */
    private Step step(GunAction a) {
        List<GunDef.Segment> segs = set().get(a);
        if (under != null && segs != null && !segs.stream().allMatch(g -> g.clip().startsWith(MotionDef.CLIP_PREFIX))) {
            return new Step(a, null, GunDef.Segment.seconds(segs));
        }
        return new Step(a, segs, segs != null ? GunDef.Segment.seconds(segs)
                : ActionTimes.fallbackSeconds(under != null ? under : def, a));
    }

    /**
     * {@code to}'s own box-in half of {@code from}'s clip: distinct {@link MotionDef} files (own
     * {@link GunDef.Segment#clip()} keys), so identity can't be read off the segment; the split pairing itself is
     * fixed by the action vocabulary.
     */
    private static final Map<GunAction, GunAction> CONTINUATION = Map.of(GunAction.MAG_IN_TACTICAL,
            GunAction.RELOAD_TACTICAL, GunAction.MAG_IN_EMPTY, GunAction.RELOAD_EMPTY);

    /** No crossfade needed: {@code to} picks up exactly where {@code from}'s clip left off. */
    private static boolean continuous(Step from, Step to) {
        if (from.segs == null || to.segs == null || CONTINUATION.get(to.action) != from.action) {
            return false;
        }
        GunDef.Segment a = from.segs.getLast();
        GunDef.Segment b = to.segs.getFirst();
        return Math.abs(a.playbackEnd() - b.playbackStart()) < 1e-4F;
    }
}
