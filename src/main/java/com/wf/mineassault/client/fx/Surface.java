package com.wf.mineassault.client.fx;

import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.IdentityHashMap;
import java.util.Map;

/** PACK_FORMAT round-sound surfaces; impact FX per surface. */
public enum Surface {
    STONE("stone"), WOOD("wood"), METAL("metal"), GLASS("glass"), WATER("water"), FLESH("flesh"), DIRT("dirt");

    private static final Map<SoundType, Surface> BY_SOUND = new IdentityHashMap<>();

    static {
        for (SoundType t : new SoundType[]{SoundType.STONE, SoundType.DEEPSLATE, SoundType.DEEPSLATE_BRICKS,
                SoundType.DEEPSLATE_TILES, SoundType.POLISHED_DEEPSLATE, SoundType.TUFF, SoundType.TUFF_BRICKS,
                SoundType.POLISHED_TUFF, SoundType.BASALT, SoundType.CALCITE, SoundType.DRIPSTONE_BLOCK,
                SoundType.NETHERRACK, SoundType.NETHER_BRICKS, SoundType.MUD_BRICKS}) {
            BY_SOUND.put(t, STONE);
        }
        for (SoundType t : new SoundType[]{SoundType.WOOD, SoundType.CHERRY_WOOD, SoundType.BAMBOO_WOOD,
                SoundType.NETHER_WOOD, SoundType.BAMBOO, SoundType.SCAFFOLDING, SoundType.LADDER}) {
            BY_SOUND.put(t, WOOD);
        }
        for (SoundType t : new SoundType[]{SoundType.METAL, SoundType.ANVIL, SoundType.CHAIN, SoundType.COPPER,
                SoundType.COPPER_BULB, SoundType.COPPER_GRATE, SoundType.LANTERN, SoundType.NETHERITE_BLOCK,
                SoundType.HEAVY_CORE, SoundType.VAULT, SoundType.TRIAL_SPAWNER}) {
            BY_SOUND.put(t, METAL);
        }
        for (SoundType t : new SoundType[]{SoundType.GLASS, SoundType.AMETHYST, SoundType.AMETHYST_CLUSTER,
                SoundType.SMALL_AMETHYST_BUD, SoundType.MEDIUM_AMETHYST_BUD, SoundType.LARGE_AMETHYST_BUD}) {
            BY_SOUND.put(t, GLASS);
        }
    }

    private final String key;

    Surface(String key) {
        this.key = key;
    }

    /** Round {@code sounds} key suffix. */
    public String key() {
        return key;
    }

    public static Surface of(SoundType t) {
        return BY_SOUND.getOrDefault(t, DIRT);
    }

    public static Surface of(BlockState s) {
        return of(s.getSoundType());
    }
}
