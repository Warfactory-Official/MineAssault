package com.wf.mineassault.pack.def;

import com.wf.mineassault.pack.api.feature.FeatureConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.util.List;
import java.util.Map;

/** Armour {@code attributes} / {@code effects} entries and the {@code set} block. Ids resolved at common setup. */
public final class ArmorBonus {
    private ArmorBonus() {
    }

    public record Attribute(ResourceLocation attribute, double amount, AttributeModifier.Operation operation) {
    }

    public record Effect(ResourceLocation effect, int amplifier) {
    }

    /**
     * Pieces sharing {@code id}; exactly one declares the bonus ({@code pieces} > 0), the rest only name the set.
     *
     * @param pieces worn members needed; 0 => member only
     */
    public record Set(ResourceLocation id, int pieces, List<Attribute> attributes, List<Effect> effects,
                      Map<ResourceLocation, FeatureConfig> features) {
        public boolean declares() {
            return pieces > 0;
        }
    }
}
