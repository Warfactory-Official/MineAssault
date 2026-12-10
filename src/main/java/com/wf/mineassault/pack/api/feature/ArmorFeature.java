package com.wf.mineassault.pack.api.feature;

import com.wf.mineassault.pack.def.ArmorDef;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** Server-side hooks of worn pack armour ({@code ArmorSlot.INSERT} excluded). */
public interface ArmorFeature<C> extends PackFeature<C> {
    /** Every server tick worn. */
    default void tick(LivingEntity wearer, ItemStack stack, ArmorDef def, C config) {
    }

    /** Incoming damage before armour; returns the amount to keep. */
    default float hurt(LivingEntity wearer, ItemStack stack, ArmorDef def, C config, DamageSource source,
                       float amount) {
        return amount;
    }
}
