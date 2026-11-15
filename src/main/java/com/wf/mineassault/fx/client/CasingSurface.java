package com.wf.mineassault.fx.client;

import java.util.IdentityHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import net.minecraft.tags.FluidTags;

/** Landing surface of a spent case; {@code key} = clip suffix and {@code casing.<key>} sound key. */
public enum CasingSurface {
    CONCRETE("concrete"), DIRT("dirt"), GRASS("grass"), METAL("metal"), MUD("mud"), WATER("water"), WOOD("wood");

    private static final Map<SoundType, CasingSurface> BY_SOUND = new IdentityHashMap<>();

    static {
        for (SoundType t : new SoundType[]{SoundType.GRASS, SoundType.MOSS, SoundType.MOSS_CARPET, SoundType.AZALEA,
                SoundType.FLOWERING_AZALEA, SoundType.ROOTED_DIRT, SoundType.HANGING_ROOTS, SoundType.VINE,
                SoundType.SWEET_BERRY_BUSH, SoundType.CROP, SoundType.WEEPING_VINES, SoundType.TWISTING_VINES}) {
            BY_SOUND.put(t, GRASS);
        }
        for (SoundType t : new SoundType[]{SoundType.MUD, SoundType.MUDDY_MANGROVE_ROOTS, SoundType.PACKED_MUD,
                SoundType.SLIME_BLOCK, SoundType.HONEY_BLOCK, SoundType.SOUL_SAND, SoundType.SOUL_SOIL,
                SoundType.MANGROVE_ROOTS}) {
            BY_SOUND.put(t, MUD);
        }
    }

    private final String key;

    CasingSurface(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    /** Case landed on {@code ground}, or sank (water in its cell or the cell above) => water. */
    public static CasingSurface of(BlockGetter level, BlockPos ground) {
        if (level.getFluidState(ground).is(FluidTags.WATER)
                || level.getFluidState(ground.above()).is(FluidTags.WATER)) {
            return WATER;
        }
        BlockState b = level.getBlockState(ground);
        CasingSurface s = BY_SOUND.get(b.getSoundType());
        if (s != null) {
            return s;
        }
        return switch (Surface.of(b.getSoundType())) {
            case STONE, GLASS -> CONCRETE;
            case METAL -> METAL;
            case WOOD -> WOOD;
            case WATER -> WATER;
            case FLESH, DIRT -> DIRT;
        };
    }
}
