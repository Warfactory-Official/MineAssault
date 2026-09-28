package com.wf.mineassault.round;

import com.wf.mineassault.MineAssault;
import com.wf.wflib.round.effect.ImpactContext;
import com.wf.wflib.round.effect.ImpactEffect;
import com.wf.wflib.round.effect.ImpactEffects;
import com.wf.wflib.round.effect.ImpactTrigger;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;

/** {@code mineassault:potion {effect, seconds = 5, amplifier = 0}}, {@code hit} only: mob effect on the target. */
public final class PotionEffect {
    public static final ResourceLocation ID = MineAssault.id("potion");

    private PotionEffect() {
    }

    /** Before pack parsing: params bound at parse. */
    public static void register() {
        ImpactEffects.registerFactory(ID, (on, p) -> {
            if (on != ImpactTrigger.HIT) {
                throw new IllegalArgumentException("potion: on hit only, got " + on.key);
            }
            ResourceKey<MobEffect> effect = ResourceKey.create(Registries.MOB_EFFECT, p.reqRl("effect"));
            int ticks = (int) Math.round(p.num("seconds", 5.0, 0.05, 3600.0) * 20);
            double amp = p.num("amplifier", 0, 0, 255);
            if (amp != Math.floor(amp)) {
                throw new IllegalArgumentException("amplifier: expected integer, got " + amp);
            }
            return new ImpactEffect() {
                @Override
                public void apply(ImpactContext ctx) {
                    if (ctx.entity() instanceof LivingEntity le) {
                        Holder<MobEffect> h = ctx.level().registryAccess().registryOrThrow(Registries.MOB_EFFECT)
                                .getHolderOrThrow(effect);
                        le.addEffect(new MobEffectInstance(h, ticks, (int) amp), ctx.shooter());
                    }
                }

                @Override
                public void check(RegistryAccess registries) {
                    if (registries.registryOrThrow(Registries.MOB_EFFECT).getHolder(effect).isEmpty()) {
                        throw new IllegalStateException("potion: effect " + effect.location() + " not registered");
                    }
                }
            };
        });
    }
}
