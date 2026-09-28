package com.wf.mineassault.client;

import com.wf.mineassault.client.anim.GunAnimator;
import com.wf.mineassault.client.anim.GunAnimator.Base;
import com.wf.mineassault.gun.ActionTimes;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.GunDef.Segment;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GunAnimatorTest {
    static final Content C = PackLoader.load(Path.of(System.getProperty("mineassault.testPacks")), ns -> false);
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));
    static final float E = 1e-5F;

    static GunDef with(Map<GunAction, List<Segment>> a) {
        GunDef d = RIFLE;
        return new GunDef(d.id(), d.display(), d.feed(), d.action(), d.fireModes(), d.burst(), d.rpm(),
                d.velocityFactor(), d.damageFactor(), d.spread(), d.recoil(), d.ads(), d.viewmodel(), d.hide(),
                d.slots(), a, d.sounds(), d.massKg(), d.coopReload(), d.bipod(), d.poseSet(), d.magazines());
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
        return a.sample(now, 0, 0, new GunAnimator.Sample());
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
        assertEquals("clip", s.fromClip);
        assertEquals(2, s.fromTime, E, "fade from draw's last frame");
        assertTrue(s.weight > 0 && s.weight < 1);
        s = at(a, 1 + GunAnimator.FADE_S + 0.01F);
        assertEquals(1, s.weight);
        assertNull(s.fromClip);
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
    void fireUsesSpeedAndFireLastFallsBack() {
        GunAnimator a = new GunAnimator(with(anims()));
        a.equip(false, 0);
        a.play(GunAction.INSPECT, 2);
        a.play(GunAction.FIRE_LAST, 3);
        assertEquals(10 + 1, at(a, 3.01F).fromTime, E, "fades from inspect's pose at the interrupt");
        GunAnimator.Sample s = at(a, 3.1F);
        assertEquals(GunAction.FIRE, s.action, "fire interrupts inspect; fireLast -> fire");
        assertEquals(3.2F, s.time, E, "speed 2");
        assertEquals(1, at(a, 3 + GunAnimator.FIRE_FADE_S + 0.001F).weight, "short fire fade");
        assertFalse(a.busy(3.26F), "0.5 s clip / speed 2");
    }

    @Test
    void internalLoadSequence() {
        Map<GunAction, List<Segment>> m = anims();
        m.put(GunAction.LOAD_START, List.of(seg(40, 41)));
        m.put(GunAction.LOAD_LOOP, List.of(seg(42, 42.5F)));
        GunAnimator a = new GunAnimator(with(m));
        a.equip(false, 0);
        a.load(3, 5);
        assertEquals(GunAction.LOAD_START, at(a, 5.5F).action);
        assertEquals(GunAction.LOAD_LOOP, at(a, 6.1F).action);
        assertEquals(42.1F, at(a, 6.6F).time, E, "second loop restarts the clip");
        assertEquals(GunAction.LOAD_LOOP, at(a, 7.4F).action);
        assertFalse(a.busy(7.51F), "authored loadStart: absent loadEnd takes 0 s");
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
        GunAnimator.Sample s = a.sample(5.5F, 0.25F, 0, new GunAnimator.Sample());
        assertEquals(20.25F, s.time, E, "aim scrubbed by ADS progress");
        a.base(Base.SPRINT, 6);
        s = at(a, 6.05F);
        assertEquals(30.05F, s.time, E);
        assertTrue(s.weight < 1, "base change fades");
        assertEquals(30.5F, at(a, 8.5F).time, E, "sprint loops over its 2 s");
    }
}
