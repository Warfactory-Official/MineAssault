package com.wf.mineassault.fx.client;

import com.wf.mineassault.fx.GunSound;
import com.wf.wflib.audio.api.AudioCategory;
import com.wf.wflib.audio.api.SoundSpec;
import com.wf.wflib.audio.api.client.Emitter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Pack gun sounds as WFLib emitters: reach = pack {@code range}, loudness = pack {@code volume}. */
public final class RangedSounds {
    private RangedSounds() {
    }

    public static Emitter following(Entity e, SoundSpec s) {
        return Emitter.following(s, AudioCategory.WEAPONS, e, Vec3.ZERO, false);
    }

    /** Pitch rolled by the server: one roll for every listener. */
    public static Emitter at(GunSound g) {
        return Emitter.at(new SoundSpec(g.event(), g.volume(), g.pitch(), 0, g.range(), 0), AudioCategory.WEAPONS,
                g.x(), g.y(), g.z(), g.seed());
    }
}
