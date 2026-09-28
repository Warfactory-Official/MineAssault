package com.wf.mineassault.compat.wfweight;

import com.warfactory.ultimateweight.api.IWeightCompatProvider;
import com.warfactory.ultimateweight.api.WeightCompatRegistry;
import com.wf.mineassault.gun.Weights;
import net.minecraft.world.item.ItemStack;

import java.util.OptionalDouble;

/** Class-loaded only with wfweight present. */
public final class WFWeightCompat implements IWeightCompatProvider {
    static final int PRIORITY = 200;

    public static void register() {
        WeightCompatRegistry.register(new WFWeightCompat());
    }

    @Override
    public OptionalDouble getUnitWeight(Object stack) {
        return stack instanceof ItemStack s ? Weights.unit(s) : OptionalDouble.empty();
    }

    @Override
    public int getPriority() {
        return PRIORITY;
    }
}
