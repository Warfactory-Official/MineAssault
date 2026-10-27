package com.wf.mineassault.fx;

import com.wf.wflib.audio.SoundSpec;
import com.wf.mineassault.client.fx.Suppression;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.wflib.magazine.MagContents;
import com.wf.mineassault.net.HitConfirm;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.round.Round;
import com.wf.wflib.ammo.Ammo;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sound keys + cue times (both sides), suppression near-miss math. */
class GunFxTest {
    static final Content C = PackLoader.link(PackLoader.load(List.of(), Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));

    private static GunDef rifle(java.util.Map<String, SoundSpec> sounds, GunDef.Flash flash) {
        GunDef r = RIFLE;
        return new GunDef(r.id(), r.display(), r.feed(), r.action(), r.fireModes(), r.burst(), r.rpm(),
                r.velocityFactor(), r.damageFactor(), r.barrelMm(), r.spread(), r.recoil(), r.ads(), r.hide(), r.rails(), r.slots(),
                r.animations(), sounds, r.massKg(), r.coopReload(), r.bipod(), r.poseSet(), flash, r.parts(),
                r.effects(), r.crosshair(), r.magazines(), r.guided(), r.disposable(), r.sprint(), r.pose(),
                r.semanticRig(), r.layers(), r.massProperties(), r.operations(), r.animationFamily(), r.commits(), r.tails(), r.barrel(), r.cycle());
    }

    @Test
    void fireKeysFallBackToFire() {
        SoundSpec fire = RIFLE.sounds().get("fire");
        assertSame(fire, GunSoundKeys.fire(RIFLE, null, true, false), "no fireSuppressed => fire");
        assertSame(fire, GunSoundKeys.fire(RIFLE, null, false, true), "no fireLast => fire");
        assertNull(GunSoundKeys.fire(C.guns().get(ResourceLocation.parse("matestg:lmg")), null, false, false));
    }

    @Test
    void roundFireKeysOverrideGunKeys() {
        SoundSpec sub = new SoundSpec(ResourceLocation.parse("matestg:sub"), 1, 1, 0, 16, 0);
        var v = Ammo.variant(ResourceLocation.parse("wflib:9x19/ball"));
        Round r = new Round(v, Ammo.calibre(v.calibre()), Map.of("fire", sub));
        assertSame(sub, GunSoundKeys.fire(RIFLE, r, false, false), "round fire > gun fire");
        assertSame(RIFLE.sounds().get("fire3p"), GunSoundKeys.fire3p(RIFLE, r, false, true), "gun fire3p > round fire");
        SoundSpec supp = RIFLE.sounds().get("fireSuppressed");
        if (supp != null) {
            assertSame(supp, GunSoundKeys.fire(RIFLE, r, true, false), "gun fireSuppressed > round fire");
        }
    }

    /** kill > hitHead > hit; kill without its own key plays the hit chain. */
    @Test
    void hitKeysFallBack() {
        SoundSpec hit = RIFLE.sounds().get("hit");
        assertSame(hit, GunSoundKeys.hit(RIFLE, HitConfirm.Kind.HIT));
        assertSame(RIFLE.sounds().get("hitHead"), GunSoundKeys.hit(RIFLE, HitConfirm.Kind.HEAD));
        assertSame(RIFLE.sounds().get("kill"), GunSoundKeys.hit(RIFLE, HitConfirm.Kind.KILL));
        java.util.Map<String, SoundSpec> onlyHit = java.util.Map.of("hit", hit);
        GunDef plain = rifle(onlyHit, RIFLE.flash());
        assertSame(hit, GunSoundKeys.hit(plain, HitConfirm.Kind.KILL), "no kill, no hitHead => hit");
        assertSame(hit, GunSoundKeys.hit(plain, HitConfirm.Kind.HEAD), "no hitHead => hit");
        assertNull(GunSoundKeys.hit(C.guns().get(ResourceLocation.parse("matestg:shotgun")), HitConfirm.Kind.KILL));
    }

    /** Integral suppressor ({@code flash: suppressed}) == fitted suppressor for every sound key. */
    @Test
    void integralSuppressorIsSuppressed() {
        GunState bare = new GunState(Optional.empty(), MagContents.EMPTY, Optional.empty(), Bolt.READY,
                RIFLE.fireModes().getFirst(), Map.of());
        assertFalse(GunSoundKeys.suppressed(RIFLE, bare));
        GunDef integral = rifle(RIFLE.sounds(), GunDef.Flash.SUPPRESSED);
        assertTrue(GunSoundKeys.suppressed(integral, bare));
    }

    @Test
    void eventSoundsAuthoredElseClassDefault() {
        SoundSpec authored = new SoundSpec(ResourceLocation.parse("matestg:custom"), 1, 1, 0, 16, 0);
        GunDef withKey = rifle(Map.of("magSeated", authored), RIFLE.flash());
        assertSame(authored, GunSoundClass.resolve(withKey, GunSoundEvent.MAG_SEATED));
        GunDef bare = rifle(Map.of(), RIFLE.flash());
        assertEquals("mineassault:gun.mag_empty.rifle", GunSoundClass.resolve(bare, GunSoundEvent.MAG_SEATED_EMPTY).event().toString());
        assertEquals("mineassault:gun.sprint.rifle", GunSoundClass.resolve(bare, GunSoundEvent.SPRINT_LOOP).event().toString());
    }

    @Test
    void seatedStepsAndTimes() {
        assertEquals(GunSoundEvent.MAG_SEATED, GunSoundKeys.seatedEvent(RIFLE, GunAction.RELOAD_QUICK, false));
        assertEquals(GunSoundEvent.MAG_SEATED_EMPTY, GunSoundKeys.seatedEvent(RIFLE, GunAction.MAG_IN_TACTICAL, true));
        assertNull(GunSoundKeys.seatedEvent(RIFLE, GunAction.CHARGE, true));
        GunDef noClip = rifle(Map.of(), RIFLE.flash());
        assertTrue(GunSoundKeys.seatedAt(noClip, GunAction.MAG_IN_TACTICAL) >= 0);
    }

    @Test
    void othersHearThirdPersonKeys() {
        assertSame(RIFLE.sounds().get("fire3p"), GunSoundKeys.fire3p(RIFLE, null, false, true));
        assertSame(RIFLE.sounds().get("fireSuppressed3p"), GunSoundKeys.fire3p(RIFLE, null, true, false));
        GunDef pistol = C.guns().get(ResourceLocation.parse("matestg:pistol"));
        assertNull(GunSoundKeys.fire3p(pistol, null, true, false));
        GunDef shotgun = C.guns().get(ResourceLocation.parse("matestg:shotgun"));
        assertSame(shotgun.sounds().get("fireSuppressed"), GunSoundKeys.fire3p(shotgun, null, true, false),
                "fireSuppressed before fire3p");
        assertSame(RIFLE.sounds().get("fireDistant"), GunSoundKeys.fireDistant(RIFLE, null, false));
        assertNull(GunSoundKeys.fireDistant(RIFLE, null, true), "suppressor => no distant report");
    }

    /** reloadTactical = [0..1 s at 1x, 1..2.5 at 1.2x]: "reloadTactical.1" plays at the second segment's start. */
    @Test
    void segmentSoundsCueAtTheirSegmentStart() {
        List<Float> at = new ArrayList<>();
        GunSoundKeys.step(RIFLE, GunAction.RELOAD_TACTICAL, 2.0F, (t, s) -> at.add(t));
        assertEquals(List.of(3.0F), at);
    }

    @Test
    void nearMissesSuppressOnlyInsideTheRadius() {
        Vec3 eye = new Vec3(0, 0, 0);
        Vec3 c = Suppression.closest(new Vec3(-20, 1, 0), new Vec3(20, 1, 0), eye);
        assertEquals(new Vec3(0, 1, 0), c);
        double fast = Suppression.radius(900 / 20.0);
        double slow = Suppression.radius(300 / 20.0);
        assertTrue(slow < fast, "slower round, smaller near-miss radius");
        assertTrue(Suppression.impulse(1, fast) > Suppression.impulse(2, fast));
        assertEquals(0, Suppression.impulse(fast, fast));
        assertEquals(0, Suppression.nearMiss(7, 7, false, 0.5, 45), "own round never suppresses");
        assertEquals(0, Suppression.nearMiss(7, 8, true, 0.5, 45), "resting round");
        assertTrue(Suppression.nearMiss(7, 8, false, 0.5, 45) > 0, "another shooter's near miss");
    }
}
