package com.wf.mineassault.pack.api.feature;

import com.mojang.serialization.Codec;

import java.util.Set;

/**
 * Def extension under {@code "features": {"<id>": <config>}}; registered in {@link Features#REGISTRY} before packs
 * load. Unknown id, config not decoding by {@link #codec}, or a def kind outside {@link #targets} => pack error.
 */
public interface PackFeature<C> {
    enum Target {GUN, ARMOR}

    Codec<C> codec();

    Set<Target> targets();
}
