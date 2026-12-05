package com.wf.mineassault.pack;

import com.wf.mineassault.anim.GunAnimator;
import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MotionResolverTest {
    private static final Content BASE = PackTestHost.load(List.of(), PackLoaderTest.PACKS, PackLoaderTest.MODS);

    @Test
    void familyClipFillsMissingActionButNeverOverridesGunClip() {
        var rifle = BASE.guns().get(PackLoaderTest.rl("matestg:rifle"));
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = rifle.withAnimationFamily(family);
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_inspect"), family, GunAction.INSPECT,
                ResourceLocation.parse("test:models/motion.glb"), "inspect", 0, 2, 1);
        var motions = Map.of(motion.id(), motion);

        var resolved = MotionResolver.withFamilyMotions(motions, member, false);
        assertEquals("@motion/test:motion/ak_inspect", resolved.animations().get(GunAction.INSPECT).getFirst().clip());
        assertEquals(2F, resolved.animations().get(GunAction.INSPECT).getFirst().end());
        GunAnimator animator = new GunAnimator(resolved);
        animator.play(GunAction.INSPECT, 0);
        var sample = animator.sample(0.5F, 0, new GunAnimator.Sample());
        assertEquals("@motion/test:motion/ak_inspect", sample.clip);
        assertEquals(GunAction.INSPECT, sample.action);

        EnumMap<GunAction, List<GunDef.Segment>> exact = new EnumMap<>(GunAction.class);
        exact.putAll(member.animations());
        exact.put(GunAction.INSPECT, List.of(new GunDef.Segment("gun_inspect", 0, 1, 1)));
        var exactMember = member.withAnimations(exact);
        assertEquals("gun_inspect", MotionResolver.withFamilyMotions(motions, exactMember, false).animations()
                .get(GunAction.INSPECT).getFirst().clip());
    }

    @Test
    void familySprintIsDrivenByTheClipAndGunSprintWins() {
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_sprint"), family, GunAction.SPRINT,
                ResourceLocation.parse("test:models/sprint.glb"), "sprint", 0, 0.8F, 1.1F);
        var resolved = MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false);
        assertEquals(GunDef.Sprint.FAMILY, resolved.sprint());
        assertEquals(motion.clipKey(), resolved.animations().get(GunAction.SPRINT).getFirst().clip());

        var own = member.withAnimations(Map.of(GunAction.SPRINT, List.of(new GunDef.Segment("gun_sprint", 0, 1, 1))));
        assertEquals(GunDef.Sprint.BASE, MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), own, false).sprint());
    }

    @Test
    void reversePlaysTheWindowsLastFirstBackward() {
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_takedown"), family, GunAction.TAKEDOWN,
                ResourceLocation.parse("test:models/draw.glb"), "draw", 0, 0.35F, 1, List.of(0.05F), null, 0, true);
        assertEquals(List.of(new GunDef.Segment(motion.clipKey(), 0.05F, 0.35F, 1, true),
                        new GunDef.Segment(motion.clipKey(), 0, 0.05F, 1, true)),
                MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false).animations()
                        .get(GunAction.TAKEDOWN));
    }

    @Test
    void cutsSplitTheFamilyWindowIntoSegments() {
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_reload"), family, GunAction.RELOAD_TACTICAL,
                ResourceLocation.parse("test:models/motion.glb"), "reloadTactical", 0, 2, 1, List.of(0.35F, 0.9F));
        var segments = MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false).animations()
                .get(GunAction.RELOAD_TACTICAL);
        assertEquals(List.of(new GunDef.Segment(motion.clipKey(), 0, 0.35F, 1), new GunDef.Segment(motion.clipKey(),
                0.35F, 0.9F, 1), new GunDef.Segment(motion.clipKey(), 0.9F, 2, 1)), segments);
    }

    @Test
    void tailPlaysOnUnderTheEndFade() {
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of(), Map.of(), Map.of());
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_reload"), family, GunAction.RELOAD_TACTICAL,
                ResourceLocation.parse("test:models/motion.glb"), "reloadTactical", 0, 2, 1, List.of(), 1.5F, 0.4F);
        var resolved = MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false);
        assertEquals(0.4F, resolved.tails().get(GunAction.RELOAD_TACTICAL));
        assertEquals(1.5F, resolved.commits().get(GunAction.RELOAD_TACTICAL));
        GunAnimator animator = new GunAnimator(resolved);
        animator.play(GunAction.RELOAD_TACTICAL, 0);
        var sample = animator.sample(2.2F, 0, new GunAnimator.Sample());
        assertEquals(null, sample.action);
        assertEquals(1, sample.fromCount);
        assertEquals(motion.clipKey(), sample.fromClip[0]);
        assertEquals(2.2F, sample.fromTime[0], 1e-5F, "clip advances past end under the fade");
        assertEquals(0, animator.sample(2.5F, 0, new GunAnimator.Sample()).fromCount, "faded out after the tail");
    }
}
