package com.wf.mineassault.client.fx;

import com.wf.mineassault.net.GunSound;
import com.wf.wflib.audio.AudioCategory;
import com.wf.wflib.audio.SoundSpec;
import com.wf.wflib.audio.client.Emitter;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Pack gun sounds as WFLib emitters: reach = pack {@code range}, loudness = pack {@code volume}. */
public final class RangedSounds {
    private RangedSounds() {
    }

    public static SoundInstance following(Entity e, SoundSpec s) {
        return Emitter.following(s, AudioCategory.WEAPONS, e, Vec3.ZERO, false);
    }

    /** Pitch rolled by the server: one roll for every listener. */
    public static SoundInstance at(GunSound g) {
        return Emitter.at(new SoundSpec(g.event(), g.volume(), g.pitch(), 0, g.range(), 0), AudioCategory.WEAPONS,
                g.x(), g.y(), g.z(), g.seed());
    }
}
