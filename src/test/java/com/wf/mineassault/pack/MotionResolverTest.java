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
import com.wf.wflib.platform.ids.Ids;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotionResolverTest {
    private static final Content BASE = PackTestHost.load(List.of(), PackLoaderTest.PACKS, PackLoaderTest.MODS);

    @Test
    void familyClipFillsMissingActionButNeverOverridesGunClip() {
        var rifle = BASE.guns().get(PackLoaderTest.rl("matestg:rifle"));
        ResourceLocation family = Ids.parse("test:ak");
        var member = rifle.withAnimationFamily(family);
        var motion = new MotionDef(Ids.parse("test:motion/ak_inspect"), family, GunAction.INSPECT,
                Ids.parse("test:models/motion.glb"), "inspect", 0, 2, 1);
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
        ResourceLocation family = Ids.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(Ids.parse("test:motion/ak_sprint"), family, GunAction.SPRINT,
                Ids.parse("test:models/sprint.glb"), "sprint", 0, 0.8F, 1.1F);
        var resolved = MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false);
        assertEquals(GunDef.Sprint.FAMILY, resolved.sprint());
        assertEquals(motion.clipKey(), resolved.animations().get(GunAction.SPRINT).getFirst().clip());

        var own = member.withAnimations(Map.of(GunAction.SPRINT, List.of(new GunDef.Segment("gun_sprint", 0, 1, 1))));
        assertEquals(GunDef.Sprint.BASE, MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), own, false).sprint());
    }

    @Test
    void reversePlaysTheWindowsLastFirstBackward() {
        ResourceLocation family = Ids.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(Ids.parse("test:motion/ak_takedown"), family, GunAction.TAKEDOWN,
                Ids.parse("test:models/draw.glb"), "draw", 0, 0.35F, 1, List.of(0.05F), null, 0, true);
        assertEquals(List.of(new GunDef.Segment(motion.clipKey(), 0.05F, 0.35F, 1, true),
                        new GunDef.Segment(motion.clipKey(), 0, 0.05F, 1, true)),
                MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false).animations()
                        .get(GunAction.TAKEDOWN));
    }

    @Test
    void cutsSplitTheFamilyWindowIntoSegments() {
        ResourceLocation family = Ids.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of());
        var motion = new MotionDef(Ids.parse("test:motion/ak_reload"), family, GunAction.RELOAD_TACTICAL,
                Ids.parse("test:models/motion.glb"), "reloadTactical", 0, 2, 1, List.of(0.35F, 0.9F));
        var segments = MotionResolver.withFamilyMotions(Map.of(motion.id(), motion), member, false).animations()
                .get(GunAction.RELOAD_TACTICAL);
        assertEquals(List.of(new GunDef.Segment(motion.clipKey(), 0, 0.35F, 1), new GunDef.Segment(motion.clipKey(),
                0.35F, 0.9F, 1), new GunDef.Segment(motion.clipKey(), 0.9F, 2, 1)), segments);
    }

    @Test
    void tailPlaysOnUnderTheEndFade() {
        ResourceLocation family = Ids.parse("test:ak");
        var member = BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family)
                .withAnimations(Map.of(), Map.of(), Map.of());
        var motion = new MotionDef(Ids.parse("test:motion/ak_reload"), family, GunAction.RELOAD_TACTICAL,
                Ids.parse("test:models/motion.glb"), "reloadTactical", 0, 2, 1, List.of(), 1.5F, 0.4F);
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

    @Test
    void modeSwitchWithLeverLinksOnProceduralSelector() {
        var family = Ids.parse("test:ak");
        for (var lever : new MotionDef.Held[]{null, new MotionDef.Held(0.25F, 0.45F)}) {
            var motion = new MotionDef(Ids.parse("test:motion/ak_switch"), family, GunAction.MODE_SWITCH,
                    Ids.parse("test:models/motion/ak_switch.glb"), "modeSwitch", 0, 0.7F, 1, List.of(), null, 0, false,
                    null, null, null, lever, null, false);
            assertEquals(lever != null, MotionResolver.withFamilyMotions(Map.of(motion.id(), motion),
                    BASE.guns().get(PackLoaderTest.rl("matestg:rifle")).withAnimationFamily(family), true)
                    .animations().containsKey(GunAction.MODE_SWITCH));
        }
    }

    @Test
    void leverWindowRefused() {
        assertThrows(IllegalArgumentException.class, () -> lever(GunAction.MODE_SWITCH, 0.1F, 0.4F), "off centre");
        assertThrows(IllegalArgumentException.class, () -> lever(GunAction.INSPECT, 0.25F, 0.45F));
        assertThrows(IllegalArgumentException.class, () -> lever(GunAction.DRAW, 0.5F, 0.8F), "past the end");
        assertEquals(0.6F, lever(GunAction.DRAW, 0.5F, 0.6F).lever().to());
    }

    private static MotionDef lever(GunAction action, float from, float to) {
        return new MotionDef(Ids.parse("test:m"), Ids.parse("test:f"), action, Ids.parse("test:m.glb"), "c", 0, 0.7F, 1,
                List.of(), null, 0, false, null, null, null, new MotionDef.Held(from, to), null, false);
    }

    @Test
    void stockUnfoldsInDrawFoldsInTakedown() {
        assertEquals(1, stock(GunAction.DRAW).folded(0.1F));
        assertEquals(0, stock(GunAction.DRAW).folded(0.6F));
        assertEquals(0, stock(GunAction.TAKEDOWN).folded(0.1F));
        assertEquals(1, stock(GunAction.TAKEDOWN).folded(0.6F));
        assertThrows(IllegalArgumentException.class, () -> stock(GunAction.RELOAD_TACTICAL));
    }

    private static MotionDef stock(GunAction action) {
        return new MotionDef(Ids.parse("test:m"), Ids.parse("test:f"), action, Ids.parse("test:m.glb"), "c", 0, 0.7F, 1,
                List.of(), null, 0, false, null, null, null, null, new MotionDef.Held(0.2F, 0.5F), false);
    }
}
