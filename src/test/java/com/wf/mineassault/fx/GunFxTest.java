package com.wf.mineassault.fx;

import com.wf.mineassault.client.fx.RangedSounds;
import com.wf.mineassault.client.fx.Suppression;
import com.wf.mineassault.gun.Bolt;
import com.wf.mineassault.gun.GunState;
import com.wf.mineassault.gun.MagContents;
import com.wf.mineassault.net.HitConfirm;
import com.wf.mineassault.pack.Content;
import com.wf.mineassault.pack.PackLoader;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.valueproviders.ConstantFloat;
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
    static final Content C = PackLoader.link(PackLoader.load(null, Path.of(System.getProperty("mineassault.testPacks")), ns -> false));
    static final GunDef RIFLE = C.guns().get(ResourceLocation.parse("matestg:rifle"));

    @Test
    void fireKeysFallBackToFire() {
        GunDef.Sound fire = RIFLE.sounds().get("fire");
        assertSame(fire, GunSoundKeys.fire(RIFLE, true, false), "no fireSuppressed => fire");
        assertSame(fire, GunSoundKeys.fire(RIFLE, false, true), "no fireLast => fire");
        assertNull(GunSoundKeys.fire(C.guns().get(ResourceLocation.parse("matestg:lmg")), false, false));
    }

    /** kill > hitHead > hit; kill without its own key plays the hit chain. */
    @Test
    void hitKeysFallBack() {
        GunDef.Sound hit = RIFLE.sounds().get("hit");
        assertSame(hit, GunSoundKeys.hit(RIFLE, HitConfirm.Kind.HIT));
        assertSame(RIFLE.sounds().get("hitHead"), GunSoundKeys.hit(RIFLE, HitConfirm.Kind.HEAD));
        assertSame(RIFLE.sounds().get("kill"), GunSoundKeys.hit(RIFLE, HitConfirm.Kind.KILL));
        java.util.Map<String, GunDef.Sound> onlyHit = java.util.Map.of("hit", hit);
        GunDef plain = new GunDef(RIFLE.id(), RIFLE.display(), RIFLE.feed(), RIFLE.action(), RIFLE.fireModes(),
                RIFLE.burst(), RIFLE.rpm(), RIFLE.velocityFactor(), RIFLE.damageFactor(), RIFLE.spread(),
                RIFLE.recoil(), RIFLE.ads(), RIFLE.viewmodel(), RIFLE.hide(), RIFLE.rails(), RIFLE.slots(), RIFLE.animations(),
                onlyHit, RIFLE.massKg(), RIFLE.coopReload(), RIFLE.bipod(), RIFLE.poseSet(), RIFLE.flash(),
                RIFLE.parts(), RIFLE.effects(), RIFLE.crosshair(), RIFLE.magazines(), RIFLE.guided(),
                RIFLE.disposable(), RIFLE.sprint(), RIFLE.pose());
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
        GunDef integral = new GunDef(RIFLE.id(), RIFLE.display(), RIFLE.feed(), RIFLE.action(), RIFLE.fireModes(),
                RIFLE.burst(), RIFLE.rpm(), RIFLE.velocityFactor(), RIFLE.damageFactor(), RIFLE.spread(),
                RIFLE.recoil(), RIFLE.ads(), RIFLE.viewmodel(), RIFLE.hide(), RIFLE.rails(), RIFLE.slots(), RIFLE.animations(),
                RIFLE.sounds(), RIFLE.massKg(), RIFLE.coopReload(), RIFLE.bipod(), RIFLE.poseSet(),
                GunDef.Flash.SUPPRESSED, RIFLE.parts(), RIFLE.effects(), RIFLE.crosshair(), RIFLE.magazines(),
                RIFLE.guided(), RIFLE.disposable(), RIFLE.sprint(), RIFLE.pose());
        assertTrue(GunSoundKeys.suppressed(integral, bare));
    }

    @Test
    void othersHearThirdPersonKeys() {
        assertSame(RIFLE.sounds().get("fire3p"), GunSoundKeys.fire3p(RIFLE, false, true));
        assertSame(RIFLE.sounds().get("fireSuppressed3p"), GunSoundKeys.fire3p(RIFLE, true, false));
        GunDef pistol = C.guns().get(ResourceLocation.parse("matestg:pistol"));
        assertNull(GunSoundKeys.fire3p(pistol, true, false));
        GunDef shotgun = C.guns().get(ResourceLocation.parse("matestg:shotgun"));
        assertSame(shotgun.sounds().get("fireSuppressed"), GunSoundKeys.fire3p(shotgun, true, false),
                "fireSuppressed before fire3p");
        assertSame(RIFLE.sounds().get("fireDistant"), GunSoundKeys.fireDistant(RIFLE, false));
        assertNull(GunSoundKeys.fireDistant(RIFLE, true), "suppressor => no distant report");
    }

    /** reloadTactical = [0..1 s at 1x, 1..2.5 at 1.2x]: "reloadTactical.1" plays at the second segment's start. */
    @Test
    void segmentSoundsCueAtTheirSegmentStart() {
        List<Float> at = new ArrayList<>();
        GunSoundKeys.step(RIFLE, GunAction.RELOAD_TACTICAL, 2.0F, (t, s) -> at.add(t));
        assertEquals(List.of(3.0F), at);
    }

    /** Engine reach = max(volume, 1) x attenuation: the resolved sound attenuates over the pack range, whatever the volume. */
    @Test
    void packRangeIsTheAttenuationDistance() {
        Sound s = new Sound(ResourceLocation.parse("matest:gun/fire"), ConstantFloat.of(1), ConstantFloat.of(1), 1,
                Sound.Type.FILE, false, false, 16);
        Sound r = RangedSounds.withRange(s, 256);
        assertEquals(256, r.getAttenuationDistance());
        assertEquals(s.getLocation(), r.getLocation());
        GunDef.Sound far = RIFLE.sounds().get("fireDistant");
        assertEquals(0.8F, far.volume());
        assertEquals(256, Math.max(far.volume(), 1) * RangedSounds.withRange(s, far.range()).getAttenuationDistance());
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
