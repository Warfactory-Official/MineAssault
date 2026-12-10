package com.wf.mineassault.pack.api.feature;

import com.wf.wflib.core.api.WFRegistry;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.function.BiConsumer;

public final class Features {
    public static final WFRegistry<PackFeature<?>> REGISTRY = WFRegistry.create("mineassault:features");

    private Features() {
    }

    /** Each config with its feature, def order. */
    @SuppressWarnings("unchecked")
    public static <F extends PackFeature<?>> void each(Map<ResourceLocation, FeatureConfig> features, Class<F> kind,
                                                       BiConsumer<F, Object> visit) {
        for (FeatureConfig c : features.values()) {
            if (kind.isInstance(c.feature())) {
                visit.accept((F) c.feature(), c.config());
            }
        }
    }
}
