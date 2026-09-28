package com.wf.mineassault.client.fx;

import com.wf.mineassault.net.GunSound;
import com.wf.mineassault.pack.def.GunDef;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;

/**
 * Pack gun sounds: reach = pack {@code range} (attenuation distance of the resolved sound), loudness = pack
 * {@code volume}. Engine reach {@code max(volume, 1) * attenuation} => volume <= 1 reaches exactly {@code range}.
 */
public final class RangedSounds {
    private RangedSounds() {
    }

    /** {@code s} attenuating over {@code range}; the empty sounds unchanged. */
    public static Sound withRange(Sound s, float range) {
        if (s == SoundManager.EMPTY_SOUND || s == SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            return s;
        }
        return new Sound(s.getLocation(), s.getVolume(), s.getPitch(), s.getWeight(), s.getType(), s.shouldStream(),
                s.shouldPreload(), Math.max(1, Math.round(range)));
    }

    public static SoundInstance following(Entity e, GunDef.Sound s, float pitch) {
        return new EntityBoundSoundInstance(SoundEvent.createVariableRangeEvent(s.event()), SoundSource.PLAYERS,
                s.volume(), pitch, e, e.getRandom().nextLong()) {
            @Override
            public WeighedSoundEvents resolve(SoundManager m) {
                WeighedSoundEvents w = super.resolve(m);
                sound = withRange(sound, s.range());
                return w;
            }
        };
    }

    public static SoundInstance at(GunSound g) {
        return new SimpleSoundInstance(SoundEvent.createVariableRangeEvent(g.event()), SoundSource.PLAYERS,
                g.volume(), g.pitch(), RandomSource.create(g.seed()), g.x(), g.y(), g.z()) {
            @Override
            public WeighedSoundEvents resolve(SoundManager m) {
                WeighedSoundEvents w = super.resolve(m);
                sound = withRange(sound, g.range());
                return w;
            }
        };
    }
}
