package com.wf.mineassault.anim;

import com.wf.mineassault.anim.GunAnimator.Base;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.gun.GunActions;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.PackTestHost;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.GunDef.Segment;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.*;

class GunAnimatorTest {
    static final Content C = PackLoader.link(PackTestHost.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(Ids.parse("matestg:rifle"));
    static final float E = 1e-5F;

    static GunDef with(Map<GunAction, List<Segment>> a) {
        return RIFLE.withAnimations(a);
    }

    static GunDef sprinting(Map<GunAction, List<Segment>> a, GunDef.Sprint sprint) {
        GunDef d = with(a);
        return new GunDef(d.id(), d.display(), d.feed(), d.action(), d.fireModes(), d.burst(), d.rpm(),
                d.velocityFactor(), d.damageFactor(), d.barrelMm(), d.spread(), d.recoil(), d.ads(), d.hide(), d.rails(), d.slots(),
                a, d.sounds(), d.massKg(), d.coopReload(), d.bipod(), d.poseSet(), d.flash(), d.parts(), d.effects(),
                d.crosshair(), d.magazines(), d.mechanics(), d.disposable(), sprint, d.pose(), d.semanticRig(), d.layers(),
                d.massProperties(), d.operations(), d.animationFamily(), d.commits(), d.tails(), d.barrel(), d.cycle());
    }

    static GunDef open(Map<GunAction, List<Segment>> a) {
        GunDef d = with(a);
        return new GunDef(d.id(), d.display(), d.feed(), GunDef.Action.OPEN, d.fireModes(), d.burst(), d.rpm(),
                d.velocityFactor(), d.damageFactor(), d.barrelMm(), d.spread(), d.recoil(), d.ads(), d.hide(), d.rails(), d.slots(),
                a, d.sounds(), d.massKg(), d.coopReload(), d.bipod(), d.poseSet(), d.flash(), d.parts(), d.effects(),
                d.crosshair(), d.magazines(), d.mechanics(), d.disposable(), d.sprint(), d.pose(), d.semanticRig(), d.layers(),
                d.massProperties(), d.operations(), d.animationFamily(), d.commits(), d.tails(), d.barrel(), d.cycle());
    }

    static GunDef withLayers(GunDef d, Map<String, GunDef.AnimationLayer> layers) {
        return new GunDef(d.id(), d.display(), d.feed(), d.action(), d.fireModes(), d.burst(), d.rpm(),
                d.velocityFactor(), d.damageFactor(), d.barrelMm(), d.spread(), d.recoil(), d.ads(), d.hide(), d.rails(), d.slots(),
                d.animations(), d.sounds(), d.massKg(), d.coopReload(), d.bipod(), d.poseSet(), d.flash(), d.parts(),
                d.effects(), d.crosshair(), d.magazines(), d.mechanics(), d.disposable(), d.sprint(), d.pose(),
                d.semanticRig(), layers, d.massProperties(), d.operations(), d.animationFamily(), d.commits(), d.tails(), d.barrel(), d.cycle());
    }

    static Segment seg(float start, float end) {
        return new Segment("clip", start, end, 1);
    }

    static Map<GunAction, List<Segment>> anims() {
        Map<GunAction, List<Segment>> a = new EnumMap<>(GunAction.class);
        a.put(GunAction.IDLE, List.of(seg(0, 0)));
        a.put(GunAction.DRAW, List.of(seg(1, 2)));
        a.put(GunAction.FIRE, List.of(new Segment("clip", 3, 3.5F, 2)));
        a.put(GunAction.RELOAD_TACTICAL, List.of(seg(4, 5), seg(5, 6)));
        a.put(GunAction.INSPECT, List.of(seg(10, 14)));
        a.put(GunAction.AIM, List.of(seg(20, 21)));
        a.put(GunAction.SPRINT, List.of(seg(30, 32)));
        return a;
    }

    static GunAnimator.Sample at(GunAnimator a, float now) {
        return a.sample(now, 0, new GunAnimator.Sample());
    }

    @Test
    void jamShowsUntilTheUnjamClipHasClearedIt() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.UNJAM, List.of(seg(40, 42)));
        GunAnimator a = new GunAnimator(with(m));
        a.jammed(true, 0);
        assertTrue(at(a, 0).jammed);
        a.play(GunAction.UNJAM, 1);
        assertTrue(at(a, 2).jammed);
        assertFalse(at(a, 3.05F).jammed, "clip over, state still due");
        a.play(GunAction.INSPECT, 3.1F);
        assertFalse(at(a, 3.2F).jammed);
        a.jammed(false, 3.3F);
        a.jammed(true, 3.4F);
        assertTrue(at(a, 3.4F).jammed, "next jam");

        a.play(GunAction.UNJAM, 5);
        a.play(GunAction.INSPECT, 6);
        assertTrue(at(a, 7.1F).jammed, "interrupted");

        a.play(GunAction.UNJAM, 10);
        assertTrue(at(a, 12 + GunAnimator.CLEAR_WAIT_S + 0.1F).jammed, "refused");
    }

    @Test
    void referenceIsAimEndElseIdleStart() {
        GunAnimator.Sample s = new GunAnimator.Sample();
        GunAnimator.reference(with(anims()), true, s);
        assertEquals("clip", s.clip);
        assertEquals(21, s.time, E);
        assertEquals(1, s.weight);
        assertEquals(0, s.fromCount);
        Map<GunAction, List<Segment>> a = anims();
        a.remove(GunAction.AIM);
        a.put(GunAction.IDLE, List.of(seg(7, 9)));
        GunAnimator.reference(with(a), false, s);
        assertEquals(7, s.time, E);
        GunAnimator.reference(with(a), true, s);
        assertEquals(7, s.time, E, "no idleEmpty: idle");
        a.put(GunAction.IDLE_EMPTY, List.of(seg(12, 13)));
        GunAnimator.reference(with(a), true, s);
        assertEquals(12, s.time, E);
        GunAnimator.reference(with(new EnumMap<>(GunAction.class)), false, s);
        assertNull(s.clip);
    }

    @Test
    void emptyChamberKeepsIdleEmptyUnderActions() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.IDLE_EMPTY, List.of(new Segment("locked", 0, 0, 1)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(true, 0);
        a.play(GunAction.INSPECT, 2);
        GunAnimator.Sample s = at(a, 3);
        assertEquals(GunAction.INSPECT, s.action);
        assertEquals("locked", s.underClip, "undriven nodes (locked bolt) hold idleEmpty");
        a.equip(false, 10);
        a.play(GunAction.INSPECT, 12);
        assertNull(at(a, 13).underClip, "chambered: rest");
    }

    /** Server chambers the round when the magazine seats, CHARGE still to play. */
    @Test
    void lockedBoltWaitsForTheCharge() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.IDLE_EMPTY, List.of(new Segment("locked", 0, 0, 1)));
        m.put(GunAction.CHARGE, List.of(seg(20, 20.5F)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(true, 0);
        a.sequence(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), 5);
        a.base(Base.IDLE, 6);
        assertEquals("locked", at(a, 6.5F).underClip);
        assertEquals("locked", at(a, 7.1F).underClip);
        assertNull(at(a, 8).underClip, "charged");
        a.base(Base.IDLE_EMPTY, 9);
        a.play(GunAction.RELOAD_EMPTY, 9);
        a.base(Base.IDLE, 9.5F);
        assertNull(at(a, 9.6F).underClip, "the clip itself closes the bolt");
    }

    @Test
    void openBoltRunsHomeAndBackOntoTheSear() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.CHARGE, List.of(seg(20, 20.5F)));
        GunAnimator a = new GunAnimator(open(m));
        a.equip(false, 0);
        assertEquals(1, at(a, 5).sear, "cocked");
        a.play(GunAction.FIRE, 6, 0.12F);
        assertEquals(1, at(a, 6).sear, E);
        assertEquals(0, at(a, 6 + GunAnimator.OPEN_CYCLE_S * GunAnimator.OPEN_HOME).sear, 1e-3F, "home");
        assertEquals(1, at(a, 6 + GunAnimator.OPEN_CYCLE_S).sear, 1e-3F, "caught");
        a.play(GunAction.FIRE, 7, 0.05F);
        assertEquals(1, at(a, 7.05F).sear, 1e-3F, "caught inside the shot interval");
        a.play(GunAction.FIRE, 8, 0.12F);
        a.base(Base.IDLE_EMPTY, 8.001F);
        assertEquals(0, at(a, 8.5F).sear, 1e-3F, "dry: stays home");
        a.sequence(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), 9);
        assertTrue(at(a, 9.1F).racking);
        a.base(Base.IDLE, 9.2F);
        assertTrue(at(a, 9.3F).racking, "fed, not pulled yet");
        assertEquals(1, at(a, 40).sear, 1e-3F);
        assertFalse(at(a, 40).racking);
    }

    @Test
    void drawThenIdleWithCrossfade() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        GunAnimator.Sample s = at(a, 0.5F);
        assertEquals(GunAction.DRAW, s.action);
        assertEquals(1.5F, s.time, E);
        assertEquals(1, s.weight, "equip: no fade in");
        s = at(a, 1.05F);
        assertNull(s.action);
        assertEquals(0, s.time, E);
        assertEquals(1, s.fromCount);
        assertEquals("clip", s.fromClip[0]);
        assertEquals(2, s.fromTime[0], E, "fade from draw's last frame");
        assertTrue(s.weight > 0 && s.weight < 1);
        assertEquals(1, s.weight + s.fromWeight[0], E);
        s = at(a, 1 + GunAnimator.FADE_S + 0.01F);
        assertEquals(1, s.weight);
        assertEquals(0, s.fromCount);
        assertFalse(a.busy(1.2F));
    }

    @Test
    void segmentArraysPlayInOrderAndMatchServerTime() {
        GunDef d = with(anims());
        GunAnimator a = new GunAnimator(d);
        a.equip(false, 0);
        a.play(GunAction.RELOAD_EMPTY, 10);
        GunAnimator.Sample s = at(a, 10.5F);
        assertEquals(GunAction.RELOAD_TACTICAL, s.action, "reloadEmpty falls back to reloadTactical");
        assertEquals(4.5F, s.time, E);
        assertEquals(5.5F, at(a, 11.5F).time, E, "second segment");
        assertTrue(a.busy(11.99F));
        assertFalse(a.busy(12.01F));
        assertEquals(ActionTimes.ticks(d, GunAction.RELOAD_EMPTY, GunAction.RELOAD_TACTICAL), Math.round(2 * 20F));
    }

    @Test
    void reverseSegmentPlaysFromEndToStartWithPositiveDuration() {
        Map<GunAction, List<Segment>> animations = anims();
        animations.put(GunAction.TAKEDOWN, List.of(new Segment("draw", 0, 1, 1, true)));
        GunAnimator animator = new GunAnimator(with(animations));
        animator.play(GunAction.TAKEDOWN, 3);
        GunAnimator.Sample sample = at(animator, 3.25F);
        assertEquals(GunAction.TAKEDOWN, sample.action);
        assertEquals(0.75F, sample.time, E, "reverse playback starts at the segment end");
        assertEquals(1, animator.takedown(false), E, "reverse playback keeps a positive duration");
        sample = at(animator, 3.9F);
        assertEquals(0.1F, sample.time, E, "reverse playback approaches the segment start");
    }

    @Test
    void drawProgressRunsFromTheOffScreenEnd() {
        Map<GunAction, List<Segment>> animations = anims();
        animations.put(GunAction.TAKEDOWN, List.of(new Segment("draw", 0, 1, 1, true)));
        GunAnimator a = new GunAnimator(with(animations));
        a.equip(false, 0);
        assertEquals(0, a.drawProgress(0), E, "draw start");
        assertEquals(0.5F, a.drawProgress(0.5F), E);
        at(a, 1.5F);
        assertTrue(Float.isNaN(a.drawProgress(1.5F)), "idle");
        a.play(GunAction.TAKEDOWN, 3);
        assertEquals(1, a.drawProgress(3), E, "takedown start on screen");
        assertEquals(0.25F, a.drawProgress(3.75F), E);
        at(a, 5);
        assertEquals(0, a.drawProgress(5), E, "held takedown end stays off screen");
    }

    @Test
    void reversedOutgoingClipContinuesBackwardUnderCrossfade() {
        Map<GunAction, List<Segment>> animations = anims();
        animations.put(GunAction.TAKEDOWN, List.of(new Segment("draw", 0, 1, 1, true)));
        GunAnimator animator = new GunAnimator(with(animations));
        animator.play(GunAction.TAKEDOWN, 3);
        at(animator, 3.95F);
        animator.play(GunAction.INSPECT, 3.95F);
        GunAnimator.Sample sample = at(animator, 4.0F);
        assertEquals("draw", sample.fromClip[0]);
        assertEquals(0.0F, sample.fromTime[0], E);
        sample = at(animator, 4.05F);
        assertEquals(0.0F, sample.fromTime[0], E, "outgoing reverse clip holds at its first frame");
    }

    @Test
    void fireUsesSpeedAndFireLastFallsBack() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        a.play(GunAction.INSPECT, 2);
        a.play(GunAction.FIRE_LAST, 3);
        assertEquals(10 + 1.01F, at(a, 3.01F).fromTime[0], E, "outgoing inspect runs on under the fade");
        GunAnimator.Sample s = at(a, 3.1F);
        assertEquals(GunAction.FIRE, s.action, "fire interrupts inspect; fireLast -> fire");
        assertEquals(0, s.time, E, "base (idle) live under the shot");
        assertNotNull(s.fireClip);
        assertEquals(3.2F, s.fireTime, E, "speed 2");
        assertEquals(1, at(a, 3).fireWeight, E, "full cover from the shot: no fade-in eating the cycle");
        assertFalse(a.busy(3.1F), "a shot never blocks as an action");
        assertNull(a.action(3.26F), "0.5 s clip / speed 2");
        assertNull(at(a, 3.26F).fireClip);
    }

    @Test
    void fireCycleRunsFasterWhenTheShotGapIsShorter() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        a.play(GunAction.FIRE, 3, 0.033F);
        assertEquals(3 + 0.01F * 2 * 2, at(a, 3.01F).fireTime, E, "gap half the bolt cycle => twice the clip speed");
        assertNull(at(a, 3.13F).fireClip, "0.5 s clip / (speed 2 x rate 2)");
        a.play(GunAction.FIRE, 4, 0.2F);
        assertEquals(3 + 0.01F * 2, at(a, 4.01F).fireTime, E, "gap above the bolt cycle => real speed");
        a.play(GunAction.FIRE, 5, 0.001F);
        assertEquals(3 + 0.01F * 2 * GunAnimator.FIRE_MAX_SPEED, at(a, 5.01F).fireTime, E, "speed-up capped");
    }

    @Test
    void internalLoadSequence() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.LOAD_START, List.of(seg(40, 41)));
        m.put(GunAction.LOAD_LOOP, List.of(seg(42, 42.5F)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.load(3, false, 5);
        assertEquals(GunAction.LOAD_START, at(a, 5.5F).action);
        assertEquals(GunAction.LOAD_LOOP, at(a, 6.1F).action);
        assertEquals(42.1F, at(a, 6.6F).time, E, "second loop restarts the clip");
        assertEquals(1, at(a, 6.6F).loaded, "first round seated");
        assertEquals(2, at(a, 7.4F).loaded);
        assertEquals(GunAction.LOAD_LOOP, at(a, 7.4F).action);
        assertFalse(a.busy(7.51F), "authored loadStart: absent loadEnd takes 0 s");
        assertEquals(0, at(a, 8F).loaded, "load over: the server's count only");
    }

    @Test
    void sequencePlaysStepsInOrder() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.CHARGE, List.of(seg(20, 20.5F)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.sequence(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), 5);
        assertEquals(GunAction.RELOAD_TACTICAL, at(a, 6.5F).action);
        GunAnimator.Sample s = at(a, 7.25F);
        assertEquals(GunAction.CHARGE, s.action);
        assertEquals(20.25F, s.time, E);
        assertFalse(a.busy(7.51F));
    }

    /** Step boundary: the ended step's last pose goes under a FADE_S crossfade, not a hard switch. */
    @Test
    void stepBoundaryCrossfades() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.CHARGE, List.of(seg(20, 20.5F)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.sequence(List.of(GunAction.RELOAD_TACTICAL, GunAction.CHARGE), 5);
        at(a, 6.9F);
        GunAnimator.Sample s = at(a, 7.05F);
        assertEquals(GunAction.CHARGE, s.action);
        assertEquals(20.05F, s.time, E);
        assertTrue(s.weight > 0 && s.weight < 1, "charge fading in: " + s.weight);
        assertEquals("clip", s.fromClip[0]);
        assertEquals(6, s.fromTime[0], 1e-3F, "reload held at its end");
        assertEquals(1, at(a, 7 + GunAnimator.FADE_S + 0.01F).weight, E);
    }

    @Test
    void clipLessActionKeepsBasePoseForFallbackTime() {
        Map<GunAction, List<Segment>> m = anims();
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.play(GunAction.UNLOAD, 5);
        GunAnimator.Sample s = at(a, 5.5F);
        assertEquals(GunAction.UNLOAD, s.action);
        assertEquals(0, s.time, E, "idle pose under a clip-less action");
        assertTrue(a.busy(5 + ActionTimes.fallbackSeconds(GunAction.UNLOAD) - 0.01F));
        assertFalse(a.busy(5 + ActionTimes.fallbackSeconds(GunAction.UNLOAD) + 0.01F));
    }

    @Test
    void aimScrubsAndBaseChangesFade() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        at(a, 5);
        a.base(Base.AIM, 5);
        GunAnimator.Sample s = a.sample(5.5F, 0.25F, new GunAnimator.Sample());
        assertEquals(20.25F, s.time, E, "aim scrubbed by ADS progress");
        a.base(Base.IDLE, 6);
        assertTrue(at(a, 6.05F).weight < 1, "base change fades");
    }

    /** Bipod / selector: additive layers over any base or action, never replacing them. */
    @Test
    void layersScrubbedOverTheBaseAndActions() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.IDLE_EMPTY, List.of(seg(50, 50)));
        m.put(GunAction.BIPOD, List.of(seg(60, 60.5F)));
        m.put(GunAction.SELECTOR, List.of(seg(70, 70.2F)));
        m.put(GunAction.MODE_SWITCH, List.of(seg(80, 80.5F)));
        GunDef d = with(m);
        assertEquals(0.1F, GunAnimator.bipodStep(d), E, "clip 0.5 s => 10 ticks");
        assertEquals(1, GunAnimator.bipodStep(RIFLE), E, "no clip => instant");
        assertEquals(0.1F, GunAnimator.selectorStep(d), E, "one mode per modeSwitch (0.5 s)");
        assertEquals(Base.AIM, GunAnimator.base(d, 1, true), "bipod deployed, ADS: aim");
        assertEquals(Base.IDLE_EMPTY, GunAnimator.base(d, 0, true), "bipod deployed, empty: idleEmpty");
        GunAnimator a = new GunAnimator(d);
        a.equip(true, 0);
        GunAnimator.Sample s = new GunAnimator.Sample();
        a.layers(0.5F, 1, 0, 5, s);
        a.sample(5, 0, s);
        assertEquals(50, s.time, E, "base kept under the layers");
        assertEquals("clip", s.bipodClip);
        assertEquals(60.25F, s.bipodTime, E, "half deployed: mid clip");
        assertEquals(70.2F, s.selectorTime, E, "second of two modes: clip end");
        a.play(GunAction.INSPECT, 5);
        a.layers(1, 0.5F, 0, 5.5F, s);
        a.sample(5.5F, 0, s);
        assertEquals(GunAction.INSPECT, s.action);
        assertEquals(60.5F, s.bipodTime, E, "deployed through an action");
        assertEquals(70.1F, s.selectorTime, E, "selector between modes");
        a.layers(0, 0, 0, 5.5F, s);
        assertNull(s.bipodClip, "stowed: no bipod layer");
        assertNull(s.selectorClip, "first mode: no selector layer");
        assertNull(new GunAnimator(RIFLE).sample(1, 0, new GunAnimator.Sample()).bipodClip, "not authored");
    }

    @Test
    void persistentLayerLoopsWhileActiveAndFadesOnRelease() {
        GunDef.AnimationLayer firing = new GunDef.AnimationLayer(null, new Segment("spin", 0, 1, 1), null,
                GunDef.LayerActivation.TRIGGER_HELD, GunDef.LayerBlend.ADDITIVE, 0.15F, 0.4F);
        GunAnimator a = new GunAnimator(withLayers(with(anims()), Map.of("firing", firing)));
        a.equip(false, 0);
        GunAnimator.Sample s = new GunAnimator.Sample();

        a.layers(0, 0, 0, false, 5.25F, s);
        assertEquals(0, s.stateLayerCount, "spin layer is off after trigger release");
        a.layers(0, 0, 0, true, 5.25F, s);
        assertEquals(0, s.stateLayerCount, "fade-in starts from no contribution");
        a.layers(0, 0, 0, true, 5.5F, s);
        assertEquals(1, s.stateLayerCount);
        assertEquals("spin", s.stateLayerClip[0]);
        assertEquals(1, s.stateLayerWeight[0], E, "fade-in elapsed");
        a.layers(0, 0, 0, true, 6.5F, s);
        assertEquals("spin", s.stateLayerClip[0]);
        assertEquals(0.25F, s.stateLayerTime[0], E, "layer loops without restarting at each shot");
        a.layers(0, 0, 0, false, 6.7F, s);
        assertEquals(1, s.stateLayerCount);
        a.layers(0, 0, 0, false, 6.9F, s);
        assertTrue(s.stateLayerWeight[0] < 1, "release begins fading the persistent layer");
        a.layers(0, 0, 0, false, 7.2F, s);
        assertEquals(0, s.stateLayerCount, "faded layer is removed");
    }

    @Test
    void alternateTriggerLayerIgnoresPrimaryAndStopsOnRelease() {
        GunDef.AnimationLayer spin = new GunDef.AnimationLayer(null, new Segment("spin", 0, 1, 1), null,
                GunDef.LayerActivation.ALT_TRIGGER_HELD, GunDef.LayerBlend.OVERRIDE, 0, 0);
        GunAnimator a = new GunAnimator(withLayers(with(anims()), Map.of("rotor", spin)));
        a.equip(false, 0);
        GunAnimator.Sample s = new GunAnimator.Sample();
        a.layers(0, 0, 0, true, false, 1, s);
        assertEquals(0, s.stateLayerCount);
        a.layers(0, 0, 0, false, true, 2, s);
        assertEquals(1, s.stateLayerCount);
        assertEquals("spin", s.stateLayerClip[0]);
        a.layers(0, 0, 0, false, false, 3, s);
        assertEquals(0, s.stateLayerCount);
    }

    @Test
    void maskedSprintIsALayerPhasedByDistance() {
        GunDef d = sprinting(anims(), new GunDef.Sprint(List.of("root"), true));
        GunAnimator a = new GunAnimator(d);
        a.equip(false, 0);
        GunAnimator.Sample s = new GunAnimator.Sample();
        a.stride(2);
        a.sample(3, 0, s);
        a.layers(0, 0, 0.7F, 3, s);
        assertEquals(0, s.time, E, "base idle under the layer");
        assertEquals("clip", s.sprintClip);
        assertEquals(0.7F, s.sprintWeight, E, "weight = sprint");
        assertEquals(30.4F, s.sprintTime, E, "2 blocks x 0.2 s");
        a.stride(12);
        a.layers(0, 0, 0.7F, 3, s);
        assertEquals(30.4F, s.sprintTime, E, "12 blocks = 2.4 s wraps the 2 s window");
        a.stride(13);
        a.layers(0, 0, 0.7F, 100, s);
        assertEquals(30.6F, s.sprintTime, E, "clock is distance, not time");
        a.layers(0, 0, 0, 3, s);
        assertNull(s.sprintClip, "not sprinting: no layer");
        assertNull(new GunAnimator(with(anims())).sample(1, 0, s).sprintClip, "unmasked: no layer");
    }

    @Test
    void maskedSprintTimePhaseAndActionGate() {
        GunDef d = sprinting(anims(), new GunDef.Sprint(List.of("root"), false));
        GunAnimator a = new GunAnimator(d);
        a.equip(false, 0);
        GunAnimator.Sample s = new GunAnimator.Sample();
        a.sample(3, 0, s);
        a.layers(0, 0, 1, 3, s);
        assertEquals(31, s.sprintTime, E, "time phase: 3 s wraps the 2 s window");
        a.play(GunAction.INSPECT, 5);
        a.sample(5 + GunAnimator.FADE_S / 2, 0, s);
        a.layers(0, 0, 1, 5 + GunAnimator.FADE_S / 2, s);
        assertEquals(0.5F, s.sprintWeight, E, "action fades the layer out");
        a.sample(6, 0, s);
        a.layers(0, 0, 1, 6, s);
        assertNull(s.sprintClip, "gone while the action runs");
        a.sample(9 + GunAnimator.FADE_S / 2, 0, s);
        a.layers(0, 0, 1, 9 + GunAnimator.FADE_S / 2, s);
        assertEquals(0.5F, s.sprintWeight, E, "fades back in after the action (inspect 4 s)");
        a.sample(10, 0, s);
        a.layers(0, 0, 0.3F, 10, s);
        assertEquals(0.3F, s.sprintWeight, E, "follows sprint");
    }

    /** Scalar stand-in for the drawn pose: one linear clip => pose(t) = t, blended by weight. */
    static float pose(GunAnimator.Sample s) {
        float p = s.weight * s.time;
        float w = s.weight;
        for (int i = 0; i < s.fromCount; i++) {
            p += s.fromWeight[i] * s.fromTime[i];
            w += s.fromWeight[i];
        }
        assertEquals(1, w, E, "weights sum to 1");
        return p;
    }

    @Test
    void interruptedFadeContinuesFromThePoseOnScreen() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        at(a, 5);
        a.play(GunAction.INSPECT, 5);
        float before = pose(at(a, 5.07F));
        a.play(GunAction.RELOAD_TACTICAL, 5.07F);
        GunAnimator.Sample s = at(a, 5.07F);
        assertEquals(2, s.fromCount, "idle -> inspect fade kept under the new one");
        assertEquals(before, pose(s), E, "no pop at the interrupt");
        before = pose(at(a, 5.1F));
        a.play(GunAction.FIRE, 5.1F);
        assertEquals(before, pose(at(a, 5.1F)), E);
        assertEquals(1, at(a, 5.1F).fireWeight, E, "overlay at once (frame 0 = closed bolt)");
        assertEquals(0, at(a, 5.1F + GunAnimator.FADE_S + 1e-3F).fromCount, "reload fades out to the base");
    }

    @Test
    void nextShotRestartsTheCycle() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        at(a, 5);
        a.play(GunAction.FIRE, 5);
        a.play(GunAction.FIRE, 5.1F);
        GunAnimator.Sample s = at(a, 5.11F);
        assertEquals(3 + 0.01F * 2, s.fireTime, E, "new shot from its frame 0");
        assertEquals(1, s.fireWeight, E);
    }

    @Test
    void outgoingClipHoldsAtItsSegmentEnd() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        at(a, 5);
        a.play(GunAction.INSPECT, 5);
        a.play(GunAction.RELOAD_TACTICAL, 8.95F);
        GunAnimator.Sample s = at(a, 8.97F);
        assertEquals(13.97F, s.fromTime[0], E, "runs on");
        s = at(a, 9.05F);
        assertEquals(14, s.fromTime[0], E, "never past inspect's end into the next action on the timeline");
    }

    @Test
    void scrubbedAimIsHeldUnderAFade() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        at(a, 5);
        a.base(Base.AIM, 5);
        a.hints(0.5F);
        a.sample(5.5F, 0.5F, new GunAnimator.Sample());
        a.play(GunAction.FIRE, 6);
        GunAnimator.Sample s = a.sample(6.02F, 0.5F, new GunAnimator.Sample());
        assertEquals(20.5F, s.time, E, "aim scrub stays the base under a shot");
        assertEquals(0, s.fromCount);
        assertNotNull(s.fireClip);
    }

    /** MW Shining states: takedown(Empty), reloadQuick, ADS fire; fallbacks per PACK_FORMAT. */
    @Test
    void shiningStatesFallBack() {
        Map<GunAction, List<Segment>> m = anims();
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.play(GunAction.RELOAD_QUICK, 5);
        assertEquals(GunAction.RELOAD_TACTICAL, at(a, 5.5F).action, "no reloadQuick / reloadEmpty => tactical");
        a.play(GunAction.FIRE_LAST_ADS, 8);
        assertEquals(GunAction.FIRE, at(a, 8.1F).action, "fireLastAds -> fireLast -> fireAds -> fire");
        assertEquals(0, a.takedown(false), "no takedown clip => none");
        m.put(GunAction.TAKEDOWN, List.of(seg(40, 41.5F)));
        m.put(GunAction.FIRE_ADS, List.of(seg(50, 50.2F)));
        m.put(GunAction.RELOAD_EMPTY, List.of(seg(60, 62)));
        a = new GunAnimator(with(m));
        a.equip(false, 0);
        assertEquals(1.5F, a.takedown(true), E, "takedownEmpty -> takedown");
        a.play(GunAction.TAKEDOWN_EMPTY, 3);
        assertEquals(GunAction.TAKEDOWN, at(a, 3.2F).action);
        assertEquals(40.2F, at(a, 3.2F).time, E);
        a.play(GunAction.FIRE_LAST_ADS, 6);
        assertEquals(GunAction.FIRE_ADS, at(a, 6.1F).action);
        a.play(GunAction.RELOAD_QUICK, 7);
        assertEquals(GunAction.RELOAD_EMPTY, at(a, 7.5F).action, "reloadQuick -> reloadEmpty");
        assertEquals(ActionTimes.ticks(with(m), GunActions.QUICK), 40, "server time = clip");
        assertTrue(GunAnimator.reloading(GunAction.RELOAD_QUICK));
        assertEquals(GunAction.FIRE_LAST_ADS, GunAnimator.shotAction(true, true));
        assertEquals(GunAction.FIRE, GunAnimator.shotAction(false, false));
    }

    static GunAnimator checking(Map<GunAction, Float> commits) {
        Map<GunAction, List<Segment>> a = anims();
        a.put(GunAction.MAG_CHECK, List.of(seg(40, 41), seg(41, 42)));
        return new GunAnimator(with(a).withAnimations(a, commits, Map.of()));
    }

    @Test
    void magCheckRevealsOnceAtItsCommit() {
        GunAnimator a = checking(Map.of(GunAction.MAG_CHECK, 1.25F));
        a.play(GunAction.MAG_CHECK, 10);
        assertEquals(GunAction.MAG_CHECK, a.action(10.5F));
        assertFalse(a.claimReveal(10));
        assertFalse(a.claimReveal(11.2F));
        assertTrue(a.claimReveal(11.25F));
        assertFalse(a.claimReveal(11.5F));
    }

    @Test
    void magCheckWithoutCommitRevealsAtItsEndEvenAfterSampling() {
        GunAnimator a = checking(Map.of());
        a.play(GunAction.MAG_CHECK, 10);
        assertFalse(a.claimReveal(11.9F));
        at(a, 12.5F);
        assertTrue(a.claimReveal(12.5F));
    }

    @Test
    void interruptedMagCheckNeverReveals() {
        List<java.util.function.Consumer<GunAnimator>> interrupts = List.of(
                a -> a.play(GunAction.FIRE, 10.5F),
                a -> a.play(GunAction.RELOAD_TACTICAL, 10.5F),
                a -> a.sequence(List.of(GunAction.RELOAD_TACTICAL), 10.5F),
                a -> a.hold(GunAction.SERVICE, 10.5F, 1),
                a -> a.cancel(10.5F),
                a -> a.equip(false, 10.5F));
        for (var interrupt : interrupts) {
            GunAnimator a = checking(Map.of(GunAction.MAG_CHECK, 1F));
            a.play(GunAction.MAG_CHECK, 10);
            interrupt.accept(a);
            assertFalse(a.claimReveal(100));
        }
    }

    @Test
    void inspectRevealsOnlyWithCommit() {
        GunAnimator plain = checking(Map.of());
        plain.play(GunAction.INSPECT, 10);
        assertFalse(plain.claimReveal(100));
        GunAnimator a = checking(Map.of(GunAction.INSPECT, 1.5F));
        a.play(GunAction.INSPECT_EMPTY, 10);
        assertFalse(a.claimReveal(11.4F));
        assertTrue(a.claimReveal(11.5F), "commit of the clip played: inspectEmpty falls back to inspect");
    }

    @Test
    void familyMotionCommitReveals() {
        var family = Ids.parse("t:family");
        var motion = new com.wf.mineassault.pack.def.MotionDef(Ids.parse("t:check"), family, GunAction.MAG_CHECK,
                Ids.parse("t:model"), "check", 1, 3, 1, List.of(), 0.75F, 0);
        Map<GunAction, List<Segment>> m = anims();
        GunDef d = with(m);
        d = new GunDef(d.id(), d.display(), d.feed(), d.action(), d.fireModes(), d.burst(), d.rpm(),
                d.velocityFactor(), d.damageFactor(), d.barrelMm(), d.spread(), d.recoil(), d.ads(), d.hide(), d.rails(),
                d.slots(), m, d.sounds(), d.massKg(), d.coopReload(), d.bipod(), d.poseSet(), d.flash(), d.parts(),
                d.effects(), d.crosshair(), d.magazines(), d.mechanics(), d.disposable(), d.sprint(), d.pose(),
                d.semanticRig(), d.layers(), d.massProperties(), d.operations(), family, d.commits(), d.tails(),
                d.barrel(), d.cycle());
        GunAnimator a = new GunAnimator(com.wf.mineassault.pack.MotionResolver.withFamilyMotions(
                Map.of(motion.id(), motion), d, false));
        a.play(GunAction.MAG_CHECK, 10);
        assertFalse(a.claimReveal(10.7F));
        assertTrue(a.claimReveal(10.75F));
    }
}
