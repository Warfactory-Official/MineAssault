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
import static org.junit.jupiter.api.Assertions.assertFalse;

class MotionResolverTest {
    private static final Content BASE = PackLoader.load(null, PackLoaderTest.PACKS, PackLoaderTest.MODS);

    private static GunDef withAnimations(GunDef source, Map<GunAction, List<GunDef.Segment>> animations) {
        return new GunDef(source.id(), source.display(), source.feed(), source.action(), source.fireModes(),
                source.burst(), source.rpm(), source.velocityFactor(), source.damageFactor(), source.spread(),
                source.recoil(), source.ads(), source.viewmodel(), source.hide(), source.rails(), source.slots(),
                animations, source.sounds(), source.massKg(), source.coopReload(), source.bipod(), source.poseSet(),
                source.flash(), source.parts(), source.effects(), source.crosshair(), source.magazines(), source.guided(),
                source.disposable(), source.sprint(), source.pose(), source.anchors(), source.semanticRig(),
                source.layers(), source.massProperties(), source.operations(), source.animationFamily());
    }

    @Test
    void familyClipFillsMissingActionButNeverOverridesGunClip() {
        var rifle = BASE.guns().get(PackLoaderTest.rl("matestg:rifle"));
        ResourceLocation family = ResourceLocation.parse("test:ak");
        var member = rifle.withAnimationFamily(family);
        var motion = new MotionDef(ResourceLocation.parse("test:motion/ak_inspect"), family, GunAction.INSPECT,
                ResourceLocation.parse("test:models/motion.glb"), "inspect", 0, 2, 1);
        Content withMotion = new Content(BASE.packs(), BASE.calibres(), BASE.rounds(), BASE.roundSounds(),
                BASE.magazines(), BASE.guns(), BASE.attachments(), BASE.poseSets(), BASE.semanticRigs(),
                Map.of(motion.id(), motion), BASE.motionRigs(), BASE.motionTargets(), BASE.unlinked());

        var fallback = MotionResolver.familyFallbacks(withMotion, member);
        assertEquals("@motion/test:motion/ak_inspect", fallback.get(GunAction.INSPECT).getFirst().clip());
        assertEquals(2F, fallback.get(GunAction.INSPECT).getFirst().end());
        GunAnimator animator = new GunAnimator(member, fallback);
        animator.play(GunAction.INSPECT, 0);
        var sample = animator.sample(0.5F, 0, new GunAnimator.Sample());
        assertEquals("@motion/test:motion/ak_inspect", sample.clip);
        assertEquals(GunAction.INSPECT, sample.action);

        EnumMap<GunAction, List<GunDef.Segment>> exact = new EnumMap<>(GunAction.class);
        exact.putAll(member.animations());
        exact.put(GunAction.INSPECT, List.of(new GunDef.Segment("gun_inspect", 0, 1, 1)));
        var exactMember = withAnimations(member, exact);
        assertFalse(MotionResolver.familyFallbacks(withMotion, exactMember).containsKey(GunAction.INSPECT));
    }
}
