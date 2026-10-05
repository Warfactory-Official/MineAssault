package com.wf.mineassault.pack;

import com.wf.mineassault.pack.def.GunAction;
import com.wf.mineassault.pack.def.GunDef;
import com.wf.mineassault.pack.def.MotionDef;
import com.wf.mineassault.client.anim.GunAnimator;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MotionResolverTest {
    private static final Content BASE = PackLoader.load(List.of(), PackLoaderTest.PACKS, PackLoaderTest.MODS);

    @Test
    void familyClipFillsMissingActionButNeverOverridesGunClip() {
        var rifle = BASE.guns().get(PackLoaderTest.rl("matestg:rifle"));
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = rifle.withAnimationFamily(family);
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_inspect"), family, GunAction.INSPECT,
                ResourceLocation.parse("test:models/motion.glb"), "inspect", 0, 2, 1);
        var motions = Map.of(motion.id(), motion);

        var resolved = MotionResolver.withFamilyMotions(motions, member);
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
        assertEquals("gun_inspect", MotionResolver.withFamilyMotions(motions, exactMember).animations()
                .get(GunAction.INSPECT).getFirst().clip());
    }
}
